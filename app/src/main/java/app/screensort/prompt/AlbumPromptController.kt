package app.screensort.prompt

import android.content.Context
import android.os.SystemClock
import app.screensort.L
import app.screensort.data.SettingsRepository
import app.screensort.platform.Permissions
import app.screensort.sorting.AlbumChoice
import app.screensort.sorting.AlbumPrompt
import app.screensort.sorting.ScreenshotSorter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Takes [ScreenshotSorter.prompts] one at a time, shows the album list, and files the screenshot
 * where the user chose. Runs inside [app.screensort.service.SortingService]; anything that goes
 * wrong falls back to sorting by app, so a screenshot is never left unsorted.
 */
class AlbumPromptController(
    private val context: Context,
    private val sorter: ScreenshotSorter,
    private val albumCache: AlbumCache,
    private val settings: SettingsRepository,
) {
    private val overlay = AlbumPromptOverlay(context)

    /** Runs until cancelled (the service stops). */
    suspend fun run() {
        for (prompt in sorter.prompts) {
            val choice = try {
                choose(prompt)
            } catch (e: CancellationException) {
                sorter.release(prompt) // not filed; the next pass looks at it again
                throw e
            }
            sorter.resolvePrompt(prompt, choice)
        }
    }

    private suspend fun choose(prompt: AlbumPrompt): AlbumChoice {
        val tag = "#${prompt.item.id} \"${prompt.item.displayName}\""
        val age = System.currentTimeMillis() - prompt.item.screenshotTimeMs
        if (age > STALE_MS) {
            // Queued behind other prompts for too long; asking now would be confusing.
            L.i("$tag: waited ${age / 1000}s for the album list, sorting by app instead")
            return AlbumChoice.Suggested
        }
        if (!Permissions.canDrawOverlays(context)) {
            L.w("$tag: Display over other apps is off, sorting by app instead")
            return AlbumChoice.Suggested
        }
        return try {
            val s = settings.current()
            val start = SystemClock.elapsedRealtime()
            val albums = albumCache.get(s.baseFolder)
            L.d("$tag: ${albums.size} album(s) ready in ${SystemClock.elapsedRealtime() - start} ms, opening the album list")
            val choice = withTimeoutOrNull(MAX_OPEN_MS) {
                withContext(Dispatchers.Main) { overlay.ask(prompt, albums, s.baseFolder, s.folderPattern) }
            }
            L.i("$tag: album list answered: ${choice ?: "no answer in ${MAX_OPEN_MS / 1000}s"}")
            choice ?: AlbumChoice.Suggested
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            L.e("$tag: couldn't show the album list, sorting by app instead", e)
            AlbumChoice.Suggested
        }
    }

    private companion object {
        /** A prompt not shown within this long after the screenshot is sorted by app. */
        const val STALE_MS = 5 * 60 * 1000L

        /** Upper bound for an open sheet once its countdown has been stopped by a touch. */
        const val MAX_OPEN_MS = 2 * 60 * 1000L
    }
}
