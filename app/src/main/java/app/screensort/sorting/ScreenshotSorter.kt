package app.screensort.sorting

import app.screensort.L
import app.screensort.data.SettingsRepository
import app.screensort.data.db.Outcome
import app.screensort.data.db.ProcessedDao
import app.screensort.data.db.ProcessedEntity
import app.screensort.detection.Detection
import app.screensort.detection.DetectionMethod
import app.screensort.detection.FolderNames
import app.screensort.detection.SortDecider
import app.screensort.detection.SortDecision
import app.screensort.detection.SortRules
import app.screensort.detection.SourceAppResolver
import app.screensort.platform.MediaScreenshot
import app.screensort.platform.MoveResult
import app.screensort.platform.Permissions
import app.screensort.platform.ScreenshotStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** "Sort existing" dry run: what would happen to each unsorted screenshot. */
data class ExistingPlan(val entries: List<Entry>) {
    data class Entry(val item: MediaScreenshot, val detection: Detection, val decision: SortDecision)

    val knownApp: Int = entries.count { it.decision is SortDecision.Move && it.detection.appName != null }
    val unknownApp: Int = entries.count { it.decision is SortDecision.Move && it.detection.appName == null }
    val excluded: Int = entries.count { it.decision is SortDecision.Exclude }

    /** Biggest destination folders, for the confirmation dialog. */
    val topFolders: List<Pair<String, Int>> = entries
        .mapNotNull { (it.decision as? SortDecision.Move)?.folderName }
        .groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(6).map { it.key to it.value }
}

data class SortCounts(val moved: Int = 0, val excluded: Int = 0, val failed: Int = 0, val skipped: Int = 0)

/** A new screenshot waiting for the user to pick an album ("Ask which album" is on). */
data class AlbumPrompt(
    val item: MediaScreenshot,
    val detection: Detection,
    /** The app's album: where it goes if the user doesn't pick one. */
    val suggested: SortDecision.Move,
)

sealed interface AlbumChoice {
    /** The suggested album was picked, or the list was dismissed or timed out: sort by app as usual. */
    data object Suggested : AlbumChoice

    /** An existing or new album folder below the base folder, e.g. "Recipes". */
    data class Album(val folder: String) : AlbumChoice
}

/**
 * The sorting engine: query MediaStore → detect the app → decide → move → record. Only one file
 * is processed at a time (a [Mutex]), so the live service and "Sort existing" never move the same
 * file at once.
 */
class ScreenshotSorter(
    private val store: ScreenshotStore,
    private val resolver: SourceAppResolver,
    private val settings: SettingsRepository,
    private val dao: ProcessedDao,
) {
    private val mutex = Mutex()
    private val _sorted = MutableSharedFlow<ProcessedEntity>(extraBufferCapacity = 16)

    /** Every successful move, for the service notification. */
    val sorted: SharedFlow<ProcessedEntity> = _sorted

    private val _prompts = Channel<AlbumPrompt>(Channel.UNLIMITED)

    /** Screenshots to ask about, in the order they were taken. Answer each with [resolvePrompt] or [release]. */
    val prompts: ReceiveChannel<AlbumPrompt> = _prompts

    /** Media IDs handed out as prompts and not filed yet. Later passes skip them so nobody is asked twice. */
    private val awaiting: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    data class PassResult(val moved: Int, val pending: Int)

    /**
     * Live pass, run by the service after MediaStore changes. Looks at screenshots added since
     * sorting was switched on (at most the last [LIVE_WINDOW_SEC]) that haven't been processed
     * yet. Uses file name, then usage history.
     *
     * With "Ask which album" on and [canPrompt] (the overlay permission), a screenshot taken in
     * the last [PROMPT_MAX_AGE_MS] is sent to [prompts] instead of being moved. Older ones, e.g.
     * caught up on after the service was killed, are sorted by app without asking.
     */
    suspend fun sortNew(canPrompt: Boolean = false): PassResult {
        if (!Permissions.hasAllFilesAccess()) {
            L.w("All files access is off, can't move screenshots; skipping this pass")
            return PassResult(0, 0)
        }
        val s = settings.current()
        val nowSec = System.currentTimeMillis() / 1000
        val since = maxOf(s.enabledSinceSec - 5, nowSec - LIVE_WINDOW_SEC)
        val processed = dao.allIds().toHashSet()
        val candidates = store.screenshots(addedSinceSec = since).filter { it.id !in processed && it.id !in awaiting }
        if (candidates.isNotEmpty()) L.d("Live pass: ${candidates.size} unprocessed screenshot(s) since $since")
        if (candidates.isNotEmpty() && s.askForAlbum && !canPrompt) {
            L.w("\"Ask which album\" is on but Display over other apps is off; sorting by app instead")
        }
        val ask = s.askForAlbum && canPrompt

        var moved = 0
        for (item in candidates.asReversed()) { // oldest first
            val outcome = mutex.withLock {
                when {
                    dao.isProcessed(item.id) || item.id in awaiting -> null // handled while we waited for the lock
                    ask && System.currentTimeMillis() - item.screenshotTimeMs <= PROMPT_MAX_AGE_MS -> askOrProcess(item, s.rules)
                    else -> process(item, s.rules, useUsageStats = true, moveUnknown = true)
                }
            }
            if (outcome == Outcome.SORTED) moved++
        }
        return PassResult(moved, store.pendingScreenshotCount())
    }

    /** "Sort existing screenshots", step 1: dry run with file names only (usage history isn't reliable for old files). */
    suspend fun planExisting(): ExistingPlan {
        val s = settings.current()
        val settled = dao.settledIds().toHashSet()
        val entries = store.screenshots()
            .filter { it.id !in settled && it.id !in awaiting && !FolderNames.isAlreadySorted(it.relativePath, s.baseFolder) }
            .map { item ->
                val detection = resolver.detect(item.displayName, item.screenshotTimeMs, useUsageStats = false)
                ExistingPlan.Entry(item, detection, SortDecider.decide(detection, s.rules))
            }
        L.i("Sort existing: ${entries.size} unsorted screenshot(s) found")
        return ExistingPlan(entries)
    }

    /** Step 2: do it. [moveUnknown] = false leaves screenshots with no app in the file name where they are. */
    suspend fun sortExisting(plan: ExistingPlan, moveUnknown: Boolean, onProgress: (done: Int, total: Int) -> Unit): SortCounts {
        val rules = settings.current().rules
        var counts = SortCounts()
        plan.entries.forEachIndexed { index, entry ->
            val outcome = mutex.withLock {
                // Re-read: the live service may have moved or the user deleted it since the dry run.
                // One shown in the album list right now is left to the user's pick.
                val fresh = store.get(entry.item.volumeName, entry.item.id)
                if (fresh == null || fresh.id in awaiting) null else process(fresh, rules, useUsageStats = false, moveUnknown = moveUnknown)
            }
            counts = when (outcome) {
                Outcome.SORTED -> counts.copy(moved = counts.moved + 1)
                Outcome.EXCLUDED -> counts.copy(excluded = counts.excluded + 1)
                Outcome.FAILED -> counts.copy(failed = counts.failed + 1)
                else -> counts.copy(skipped = counts.skipped + 1)
            }
            onProgress(index + 1, plan.entries.size)
        }
        L.i("Sort existing finished: $counts")
        return counts
    }

    /**
     * Sorted screenshots that aren't where the current base folder and album-name pattern would
     * put them, i.e. sorted under older settings.
     */
    fun misfiled(sorted: List<ProcessedEntity>, rules: SortRules): List<ProcessedEntity> =
        sorted.filter { !FolderNames.samePath(it.newPath, targetPath(it, rules)) }

    /** Where a sorted screenshot belongs now: its picked album, or its app's album. */
    private fun targetPath(rec: ProcessedEntity, rules: SortRules): String =
        rec.album?.let { FolderNames.relativePath(rules.baseFolder, it) }
            ?: SortDecider.targetPath(rules, rec.appName ?: FolderNames.OTHER)

    /**
     * Moves screenshots sorted under older settings into the folders the current settings give.
     * Files the user has moved elsewhere since are left alone; deleted ones are forgotten.
     */
    suspend fun refileSorted(): SortCounts {
        val rules = settings.current().rules
        var counts = SortCounts()
        for (rec in misfiled(dao.allSorted(), rules)) {
            val target = targetPath(rec, rules)
            val outcome = mutex.withLock {
                val item = store.get(rec.volumeName, rec.mediaId)
                when {
                    item == null -> {
                        dao.delete(rec.mediaId)
                        null
                    }
                    !FolderNames.samePath(item.relativePath, rec.newPath) -> {
                        L.i("Re-file #${rec.mediaId}: now in ${item.relativePath}, not where ScreenSort put it, leaving it")
                        null
                    }
                    else -> when (val result = store.move(item, target)) {
                        is MoveResult.Moved -> {
                            if (result.id != rec.mediaId) dao.delete(rec.mediaId)
                            dao.upsert(rec.copy(mediaId = result.id, displayName = result.displayName, newPath = result.relativePath))
                            L.i("Re-file #${rec.mediaId}: ${rec.newPath} → ${result.relativePath}")
                            Outcome.SORTED
                        }
                        is MoveResult.Failed -> {
                            L.e("Re-file #${rec.mediaId}: could not move to $target: ${result.reason}")
                            Outcome.FAILED
                        }
                    }
                }
            }
            counts = when (outcome) {
                Outcome.SORTED -> counts.copy(moved = counts.moved + 1)
                Outcome.FAILED -> counts.copy(failed = counts.failed + 1)
                else -> counts.copy(skipped = counts.skipped + 1)
            }
        }
        L.i("Re-file finished: $counts")
        return counts
    }

    /**
     * Files a screenshot that was shown in the album list. Picking the suggested album, dismissing
     * or timing out sorts it by app; picking another album moves it there even if something else
     * (e.g. "Sort existing") sorted it in the meantime, because the user asked for that album.
     */
    suspend fun resolvePrompt(prompt: AlbumPrompt, choice: AlbumChoice) {
        val item = prompt.item
        val picked = (choice as? AlbumChoice.Album)?.folder?.let { FolderNames.sanitize(it) }
            ?.takeUnless { it.equals(prompt.suggested.folderName, ignoreCase = true) }
        try {
            mutex.withLock {
                val fresh = store.get(item.volumeName, item.id)
                val rules = settings.current().rules
                when {
                    fresh == null -> L.i("#${item.id} \"${item.displayName}\": gone before an album was picked")
                    picked != null -> fileToAlbum(fresh, prompt, picked, rules)
                    dao.isProcessed(fresh.id) -> L.d("#${item.id}: already sorted while the album list was open")
                    else -> process(fresh, rules, useUsageStats = true, moveUnknown = true, known = prompt.detection)
                }
            }
        } finally {
            awaiting -= item.id
        }
    }

    /** Gives a prompt back without filing it (the service stopped). A later pass looks at the screenshot again. */
    fun release(prompt: AlbumPrompt) {
        awaiting -= prompt.item.id
    }

    /** Ask mode: detect and decide, then send a prompt instead of moving. Excluded and already-filed screenshots are handled as usual. */
    private suspend fun askOrProcess(item: MediaScreenshot, rules: SortRules): String? {
        if (FolderNames.isAlreadySorted(item.relativePath, rules.baseFolder)) {
            return process(item, rules, useUsageStats = true, moveUnknown = true)
        }
        val detection = resolver.detect(item.displayName, item.screenshotTimeMs, useUsageStats = true)
        val decision = SortDecider.decide(detection, rules)
        if (decision !is SortDecision.Move) return process(item, rules, useUsageStats = true, moveUnknown = true, known = detection)

        L.i("#${item.id} \"${item.displayName}\" in ${item.relativePath}: ${detection.method} → ${detection.appName ?: "unknown"} " +
            "(${detection.reason}); asking which album, suggesting ${decision.folderName}")
        awaiting += item.id
        _prompts.trySend(AlbumPrompt(item, detection, decision))
        return null
    }

    private suspend fun fileToAlbum(item: MediaScreenshot, prompt: AlbumPrompt, folder: String, rules: SortRules): String {
        val tag = "#${item.id} \"${item.displayName}\" in ${item.relativePath}"
        val target = FolderNames.relativePath(rules.baseFolder, folder)
        return when (val result = store.move(item, target)) {
            is MoveResult.Moved -> {
                val how = if (result.viaCopy) " (copy + delete fallback, new id #${result.id})" else ""
                L.i("$tag: moved to ${result.relativePath}, the album you picked$how")
                record(
                    item.copy(id = result.id, volumeName = result.volumeName, displayName = result.displayName),
                    prompt.detection, Outcome.SORTED, newPath = result.relativePath, appName = prompt.suggested.appName,
                    note = if (result.viaCopy) "copied (MediaStore update failed)" else null,
                    originalPath = item.relativePath, album = folder,
                )
            }

            is MoveResult.Failed -> {
                L.e("$tag: could not move to the album you picked, $target: ${result.reason}")
                record(item, prompt.detection, Outcome.FAILED, newPath = null, appName = prompt.suggested.appName, note = result.reason)
            }
        }
    }

    /**
     * Handles one screenshot. Returns the recorded [Outcome], or null if left untouched and unrecorded.
     * [known] skips detection when it has already been done (ask mode).
     */
    private suspend fun process(
        item: MediaScreenshot,
        rules: SortRules,
        useUsageStats: Boolean,
        moveUnknown: Boolean,
        known: Detection? = null,
    ): String? {
        val tag = "#${item.id} \"${item.displayName}\" in ${item.relativePath}"
        if (FolderNames.isAlreadySorted(item.relativePath, rules.baseFolder)) {
            L.d("$tag: already in an app folder, recording it so it's left alone")
            val none = Detection(null, null, DetectionMethod.NONE, "already in an app folder")
            record(item, none, Outcome.IN_APP_FOLDER, newPath = item.relativePath, appName = null, note = null)
            return null
        }

        val detection = known ?: resolver.detect(item.displayName, item.screenshotTimeMs, useUsageStats)
        L.i("$tag: ${detection.method} → ${detection.appName ?: "unknown"} (${detection.reason})")

        return when (val decision = SortDecider.decide(detection, rules)) {
            is SortDecision.Exclude -> {
                L.i("$tag: excluded by rule \"${decision.matchedRule}\", leaving it in place")
                record(item, detection, Outcome.EXCLUDED, newPath = null, appName = detection.appName, note = "excluded by ${decision.matchedRule}")
            }

            is SortDecision.Move -> {
                if (detection.appName == null && !moveUnknown) {
                    L.i("$tag: app unknown, left in place (sorting known apps only)")
                    return null
                }
                when (val result = store.move(item, decision.relativePath)) {
                    is MoveResult.Moved -> {
                        val how = if (result.viaCopy) " (copy + delete fallback, new id #${result.id})" else ""
                        L.i("$tag: moved to ${result.relativePath}$how")
                        record(
                            item.copy(id = result.id, volumeName = result.volumeName, displayName = result.displayName),
                            detection, Outcome.SORTED, newPath = result.relativePath, appName = decision.appName,
                            note = if (result.viaCopy) "copied (MediaStore update failed)" else null,
                            originalPath = item.relativePath,
                        )
                    }

                    is MoveResult.Failed -> {
                        L.e("$tag: could not move to ${decision.relativePath}: ${result.reason}")
                        record(item, detection, Outcome.FAILED, newPath = null, appName = decision.appName, note = result.reason)
                    }
                }
            }
        }
    }

    private suspend fun record(
        item: MediaScreenshot,
        detection: Detection,
        outcome: String,
        newPath: String?,
        appName: String?,
        note: String?,
        originalPath: String = item.relativePath,
        album: String? = null,
    ): String {
        val entity = ProcessedEntity(
            mediaId = item.id,
            volumeName = item.volumeName,
            displayName = item.displayName,
            originalPath = originalPath,
            newPath = newPath,
            appName = appName,
            packageName = detection.packageName,
            method = detection.method.name,
            outcome = outcome,
            note = note,
            takenAtMs = item.dateTakenMs ?: (item.dateAddedSec * 1000),
            processedAtMs = System.currentTimeMillis(),
            album = album,
        )
        dao.upsert(entity)
        if (outcome == Outcome.SORTED) _sorted.tryEmit(entity)
        return outcome
    }

    companion object {
        /** Live sorting catches up on at most this much history, e.g. after the service was killed. */
        const val LIVE_WINDOW_SEC = 24 * 60 * 60L

        /** Ask mode only asks about screenshots at most this old; older ones are sorted by app. */
        const val PROMPT_MAX_AGE_MS = 2 * 60 * 1000L
    }
}
