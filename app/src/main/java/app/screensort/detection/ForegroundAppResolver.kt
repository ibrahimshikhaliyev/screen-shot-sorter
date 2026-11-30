package app.screensort.detection

/** One `UsageEvents.Event.ACTIVITY_RESUMED` event, copied out of the Android API so it can be tested. */
data class AppEvent(val packageName: String, val timestampMs: Long)

sealed interface ForegroundResult {
    data class App(val packageName: String, val resumedAtMs: Long) : ForegroundResult

    /** The home screen (or the launcher's recents view) was in front, so there is no app to credit. */
    data class HomeScreen(val launcherPackage: String) : ForegroundResult

    data class NotFound(val reason: String) : ForegroundResult
}

/**
 * Works out which app was in the foreground when a screenshot was taken, from ACTIVITY_RESUMED
 * events. Pure Kotlin.
 *
 * Rule: the most recent resumed activity at or before the screenshot time wins, ignoring
 * packages that pop up *around* a screenshot without being "the app" (System UI, screenshot
 * editors, share sheet, permission dialogs, ScreenSort itself).
 *
 * The look-back window is chosen by the caller and should be long (see
 * [SourceAppResolver.DEFAULT_LOOKBACK_MS]). Someone who has been reading WhatsApp for five
 * minutes has no RESUMED event in the last 10 seconds; WhatsApp's last RESUME is five minutes old.
 *
 * Launchers are not skipped. If a launcher is the latest resumed package, the user was on the
 * home screen, and crediting the app they used before that would be wrong. The caller files
 * those screenshots under "Other".
 */
class ForegroundAppResolver(private val ignoredPackages: Set<String>) {

    fun resolve(
        resumedEvents: List<AppEvent>,
        screenshotTimeMs: Long,
        launcherPackages: Set<String>,
    ): ForegroundResult {
        val latest = resumedEvents
            .filter { it.timestampMs <= screenshotTimeMs && it.packageName !in ignoredPackages }
            .sortedBy { it.timestampMs } // stable: equal timestamps keep their original order
            .lastOrNull()
            ?: return ForegroundResult.NotFound(
                if (resumedEvents.isEmpty()) "no usage events (is Usage access granted?)"
                else "only ignored packages were resumed before the screenshot"
            )

        return if (latest.packageName in launcherPackages) {
            ForegroundResult.HomeScreen(latest.packageName)
        } else {
            ForegroundResult.App(latest.packageName, latest.timestampMs)
        }
    }

    companion object {
        /** Packages that are never "the app the screenshot was taken in". The app's own package is added at runtime. */
        val DEFAULT_IGNORED: Set<String> = setOf(
            "android", // system dialogs / resolver
            "com.android.systemui", // notification shade, screenshot UI, volume dialog
            "com.android.intentresolver", // share sheet (Android 14+)
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.google.android.as", // Pixel screenshot/"Now Playing" overlays
            "com.samsung.android.app.smartcapture", // Samsung screenshot toolbar
            "com.sec.android.app.screencapture",
            "com.miui.screenshot",
            "com.oplus.screenshot",
            "com.coloros.screenshot",
            "com.oneplus.screenshot",
            "com.huawei.screenshot",
        )
    }
}
