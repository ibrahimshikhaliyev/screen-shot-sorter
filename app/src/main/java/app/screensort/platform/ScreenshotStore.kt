package app.screensort.platform

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import app.screensort.L
import app.screensort.detection.FolderNames

data class MediaScreenshot(
    val id: Long,
    val volumeName: String,
    val displayName: String,
    val relativePath: String,
    val dateAddedSec: Long,
    val dateTakenMs: Long?,
    val mimeType: String?,
    val ownerPackage: String?,
) {
    val uri: Uri get() = MediaStore.Images.Media.getContentUri(volumeName, id)

    /**
     * Best estimate of when the screenshot was taken. DATE_ADDED is set when the system's
     * screenshot tool creates the entry, a moment after capture. It's truncated to whole seconds,
     * so this uses the end of that second.
     */
    val screenshotTimeMs: Long get() = dateAddedSec * 1000 + 999
}

/** A folder right below the base folder, i.e. a Gallery album ScreenSort can file into. */
data class AlbumInfo(
    val folder: String,
    val count: Int,
    /** Newest image in the album. */
    val cover: Uri,
    val lastAddedSec: Long,
)

sealed interface MoveResult {
    data class Moved(
        val id: Long,
        val volumeName: String,
        val relativePath: String,
        val displayName: String,
        val viaCopy: Boolean,
    ) : MoveResult

    data class Failed(val reason: String) : MoveResult
}

/**
 * MediaStore access for screenshots. Everything here needs All files access
 * (MANAGE_EXTERNAL_STORAGE). Without it, MediaStore hides other apps' files and won't let us
 * update or delete them.
 */
class ScreenshotStore(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** All external volumes: internal storage and SD card. */
    private val allVolumes: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    /** Finished (IS_PENDING = 0) screenshots, newest first. */
    fun screenshots(addedSinceSec: Long? = null): List<MediaScreenshot> {
        val selection = buildString {
            append("($SCREENSHOT_SELECTION) AND ${MediaColumns.IS_PENDING} = 0")
            if (addedSinceSec != null) append(" AND ${MediaColumns.DATE_ADDED} >= ?")
        }
        val args = SCREENSHOT_ARGS + listOfNotNull(addedSinceSec?.toString())
        return resolver.query(allVolumes, PROJECTION, selection, args.toTypedArray(), "${MediaColumns.DATE_ADDED} DESC")
            ?.use { c -> generateSequence { if (c.moveToNext()) c.toScreenshot() else null }.toList() }
            .orEmpty()
            // SQL LIKE is case-insensitive for ASCII only. Apply the exact rule from the spec again.
            .filter { FolderNames.isScreenshot(it.relativePath, it.displayName) }
    }

    fun get(volumeName: String, id: Long): MediaScreenshot? =
        resolver.query(MediaStore.Images.Media.getContentUri(volumeName, id), PROJECTION, null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.toScreenshot() else null }

    /**
     * Albums below [base] (app albums and ones the user made), most recently added to first.
     * Read from MediaStore, so the list is exactly what the Gallery shows: an album whose images
     * were all deleted is gone.
     */
    fun albums(base: String): List<AlbumInfo> {
        val normalized = FolderNames.normalizeBase(base)
        val projection = arrayOf(MediaColumns._ID, MediaColumns.VOLUME_NAME, MediaColumns.RELATIVE_PATH, MediaColumns.DATE_ADDED)
        // LIKE may over-match ("_" is a wildcard); albumFolder() applies the exact rule.
        val selection = "${MediaColumns.RELATIVE_PATH} LIKE ?"
        val albums = LinkedHashMap<String, AlbumInfo>() // key: folder, lowercase
        try {
            resolver.query(allVolumes, projection, selection, arrayOf("$normalized/%"), "${MediaColumns.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext()) {
                    val folder = FolderNames.albumFolder(c.getString(2), normalized) ?: continue
                    val key = folder.lowercase()
                    val seen = albums[key]
                    albums[key] = seen?.copy(count = seen.count + 1) ?: AlbumInfo(
                        folder = folder,
                        count = 1,
                        cover = MediaStore.Images.Media.getContentUri(c.getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY, c.getLong(0)),
                        lastAddedSec = c.getLong(3),
                    )
                }
            }
        } catch (e: Exception) {
            L.w("Couldn't list albums in $normalized", e)
        }
        return albums.values.toList()
    }

    /** Screenshots the system is still writing (IS_PENDING = 1), added in the last [withinSec] seconds. */
    fun pendingScreenshotCount(withinSec: Long = 60): Int {
        val since = System.currentTimeMillis() / 1000 - withinSec
        val queryArgs = Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "($SCREENSHOT_SELECTION) AND ${MediaColumns.IS_PENDING} = 1 AND ${MediaColumns.DATE_ADDED} >= ?",
            )
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, (SCREENSHOT_ARGS + since.toString()).toTypedArray())
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        return try {
            resolver.query(allVolumes, arrayOf(MediaColumns._ID), queryArgs, null)?.use { it.count } ?: 0
        } catch (e: Exception) {
            L.w("Couldn't count pending screenshots", e)
            0
        }
    }

    /**
     * Moves [item] into [targetRelativePath] (e.g. "Pictures/Screenshots/WhatsApp/").
     *
     * 1. Updates RELATIVE_PATH in MediaStore. MediaProvider renames the file on disk and keeps the
     *    same ID, so open content:// links (like the screenshot preview) keep working.
     * 2. If that fails, copies into a new MediaStore entry and deletes the original.
     */
    fun move(item: MediaScreenshot, targetRelativePath: String): MoveResult {
        val updateProblem = try {
            val values = ContentValues().apply { put(MediaColumns.RELATIVE_PATH, targetRelativePath) }
            val rows = resolver.update(item.uri, values, null, null)
            val after = get(item.volumeName, item.id)
            when {
                rows > 0 && after != null && FolderNames.samePath(after.relativePath, targetRelativePath) ->
                    return MoveResult.Moved(item.id, item.volumeName, after.relativePath, after.displayName, viaCopy = false)
                rows > 0 -> "update reported success but the file is in ${after?.relativePath}"
                else -> "update changed 0 rows"
            }
        } catch (e: Exception) {
            "update threw ${e.javaClass.simpleName}: ${e.message}"
        }
        L.w("MediaStore update failed for #${item.id} ($updateProblem), falling back to copy + delete")
        return copyThenDelete(item, targetRelativePath, updateProblem)
    }

    private fun copyThenDelete(item: MediaScreenshot, target: String, updateProblem: String): MoveResult {
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, item.displayName)
            put(MediaColumns.MIME_TYPE, item.mimeType ?: guessMimeType(item.displayName))
            put(MediaColumns.RELATIVE_PATH, target)
            put(MediaColumns.IS_PENDING, 1)
            // Keep the original time so the copy sorts in the same place in the gallery.
            put(MediaColumns.DATE_TAKEN, item.dateTakenMs ?: (item.dateAddedSec * 1000))
        }
        val newUri = try {
            resolver.insert(MediaStore.Images.Media.getContentUri(item.volumeName), values)
        } catch (e: Exception) {
            return MoveResult.Failed("$updateProblem; copy: insert threw ${e.message}")
        } ?: return MoveResult.Failed("$updateProblem; copy: insert returned null")

        try {
            resolver.openInputStream(item.uri).use { input ->
                requireNotNull(input) { "can't open original" }
                resolver.openOutputStream(newUri).use { output ->
                    requireNotNull(output) { "can't open copy" }
                    input.copyTo(output)
                }
            }
            resolver.update(newUri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(newUri, null, null) }
            return MoveResult.Failed("$updateProblem; copy failed: ${e.message}")
        }

        val deleted = try {
            resolver.delete(item.uri, null, null)
        } catch (e: Exception) {
            L.w("Deleting original #${item.id} threw", e)
            0
        }
        if (deleted == 0) {
            // Don't leave two copies behind.
            runCatching { resolver.delete(newUri, null, null) }
            return MoveResult.Failed("$updateProblem; copied but couldn't delete the original, so the copy was removed")
        }

        val newId = ContentUris.parseId(newUri)
        val after = get(item.volumeName, newId)
        return MoveResult.Moved(newId, item.volumeName, after?.relativePath ?: target, after?.displayName ?: item.displayName, viaCopy = true)
    }

    private fun Cursor.toScreenshot() = MediaScreenshot(
        id = getLong(0),
        volumeName = getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY,
        displayName = getString(2).orEmpty(),
        relativePath = getString(3).orEmpty(),
        dateAddedSec = getLong(4),
        dateTakenMs = if (isNull(5)) null else getLong(5),
        mimeType = getString(6),
        ownerPackage = getString(7),
    )

    private fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "heic", "heif" -> "image/heif"
        "gif" -> "image/gif"
        else -> "image/png"
    }

    private companion object {
        val PROJECTION = arrayOf(
            MediaColumns._ID,
            MediaColumns.VOLUME_NAME,
            MediaColumns.DISPLAY_NAME,
            MediaColumns.RELATIVE_PATH,
            MediaColumns.DATE_ADDED,
            MediaColumns.DATE_TAKEN,
            MediaColumns.MIME_TYPE,
            MediaColumns.OWNER_PACKAGE_NAME,
        )
        const val SCREENSHOT_SELECTION = "${MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaColumns.DISPLAY_NAME} LIKE ?"
        val SCREENSHOT_ARGS = listOf("%screenshot%", "%screenshot%")
    }
}
