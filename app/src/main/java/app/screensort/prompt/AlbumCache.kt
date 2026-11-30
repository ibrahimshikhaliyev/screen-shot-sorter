package app.screensort.prompt

import android.os.SystemClock
import app.screensort.L
import app.screensort.data.SettingsRepository
import app.screensort.platform.AlbumInfo
import app.screensort.platform.ScreenshotStore
import kotlinx.coroutines.channels.Channel

/**
 * Keeps the album list ready, so the album sheet opens without first scanning every screenshot
 * in the base folder (about a second on a phone with many of them).
 *
 * [SortingService][app.screensort.service.SortingService] calls [refresh] after each sorting
 * pass and when images are deleted. A brand-new screenshot isn't in an album yet, so the list
 * from before it was taken is exactly what the sheet needs.
 */
class AlbumCache(
    private val store: ScreenshotStore,
    private val settings: SettingsRepository,
) {
    private class Entry(val base: String, val albums: List<AlbumInfo>)

    @Volatile private var entry: Entry? = null
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    /** Albums in [base]: the cached list, or a scan now if there's none for [base] yet. */
    fun get(base: String): List<AlbumInfo> =
        entry?.takeIf { it.base == base }?.albums ?: load(base)

    /** Re-scans in the background (requests made while one runs are merged into one more). */
    fun refresh() {
        refreshes.trySend(Unit)
    }

    /** Runs the background re-scans until cancelled (the service stops). */
    suspend fun run() {
        for (request in refreshes) load(settings.current().baseFolder)
    }

    private fun load(base: String): List<AlbumInfo> {
        val start = SystemClock.elapsedRealtime()
        val albums = store.albums(base)
        entry = Entry(base, albums)
        L.d("Album list: ${albums.size} album(s) in $base, scanned in ${SystemClock.elapsedRealtime() - start} ms")
        return albums
    }
}
