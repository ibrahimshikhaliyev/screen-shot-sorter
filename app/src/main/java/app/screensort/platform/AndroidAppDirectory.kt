package app.screensort.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import app.screensort.detection.AppDirectory
import app.screensort.detection.SourceAppResolver

data class InstalledApp(val packageName: String, val label: String)

/**
 * [AppDirectory] backed by PackageManager.
 *
 * Package visibility (Android 11+): we can only see apps that match the `<queries>` intents in
 * the manifest, i.e. apps with a launcher icon, plus launchers themselves. That covers every app
 * you can take a screenshot in. It avoids QUERY_ALL_PACKAGES.
 */
class AndroidAppDirectory(context: Context) : AppDirectory {
    private val pm = context.packageManager

    private var cachedApps: List<InstalledApp>? = null
    private var cachedAt = 0L
    private var packagesSequence = 0

    /**
     * Apps with a launcher icon, sorted by label. Loading every label takes seconds on a phone with
     * many apps, which delayed the album list after each screenshot, so the list is kept until
     * an app is installed, updated or removed (or for [CACHE_MS] at most, e.g. after a language change).
     */
    @Synchronized
    fun installedApps(): List<InstalledApp> {
        val now = SystemClock.elapsedRealtime()
        val changes = pm.getChangedPackages(packagesSequence)
        cachedApps?.let { if (changes == null && now - cachedAt < CACHE_MS) return it }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION") // int-flag overload is the only one on API 30-32
        val apps = pm.queryIntentActivities(launcherIntent, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .mapNotNull { pkg -> labelFor(pkg)?.let { InstalledApp(pkg, it) } }
            .sortedBy { it.label.lowercase() }
        cachedApps = apps
        cachedAt = now
        if (changes != null) packagesSequence = changes.sequenceNumber
        return apps
    }

    override fun labelFor(packageName: String): String? = try {
        @Suppress("DEPRECATION")
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString().trim().ifEmpty { null }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    override fun packageForLabel(label: String): String? =
        installedApps().firstOrNull { it.label.equals(label.trim(), ignoreCase = true) }?.packageName

    override fun packageForMd5(md5: String): String? =
        installedApps().firstOrNull { SourceAppResolver.md5(it.packageName) == md5 }?.packageName

    override fun launcherPackages(): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(homeIntent, 0)
            // Settings declares a "FallbackHome" with priority -1000 that only runs during boot.
            // Without this filter, every screenshot of the Settings app would count as "home screen".
            .filter { it.priority >= 0 }
            .map { it.activityInfo.packageName }
            .toSet()
    }

    private companion object {
        const val CACHE_MS = 60 * 60 * 1000L
    }
}
