package app.screensort

import android.app.Application
import android.content.Context
import app.screensort.data.SettingsRepository
import app.screensort.data.db.ProcessedDatabase
import app.screensort.detection.ForegroundAppResolver
import app.screensort.detection.ScreenshotFilenameParser
import app.screensort.detection.SourceAppResolver
import app.screensort.platform.AndroidAppDirectory
import app.screensort.platform.AndroidUsageEventSource
import app.screensort.platform.ScreenshotStore
import app.screensort.prompt.AlbumCache
import app.screensort.sorting.ExistingSortController
import app.screensort.sorting.ScreenshotSorter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Hand-written dependency container (instead of Hilt). It holds one instance of each
 * long-lived object and is created once in [ScreenSortApp].
 */
class AppContainer(context: Context) {
    /** Outlives screens; used for "Sort existing". */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = SettingsRepository(context)
    val database = ProcessedDatabase.create(context)
    val appDirectory = AndroidAppDirectory(context)

    private val resolver = SourceAppResolver(
        parser = ScreenshotFilenameParser(),
        foreground = ForegroundAppResolver(ForegroundAppResolver.DEFAULT_IGNORED + context.packageName),
        apps = appDirectory,
        usage = AndroidUsageEventSource(context),
    )

    val store = ScreenshotStore(context)
    val albumCache = AlbumCache(store, settings)
    val sorter = ScreenshotSorter(store, resolver, settings, database.processedDao())
    val existingSort = ExistingSortController(appScope, sorter)
}

class ScreenSortApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.container: AppContainer get() = (applicationContext as ScreenSortApp).container
