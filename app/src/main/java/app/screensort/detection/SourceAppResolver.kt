package app.screensort.detection

import java.security.MessageDigest

/** Read-only view of installed apps. Android implementation: [app.screensort.platform.AndroidAppDirectory]. */
interface AppDirectory {
    /** Readable label (PackageManager.getApplicationLabel), or null if not installed/visible. */
    fun labelFor(packageName: String): String?

    /** Package of the installed app whose label equals [label] (ignoring case), if any. */
    fun packageForLabel(label: String): String?

    /** Installed package whose name hashes to [md5] (lowercase hex), if any. */
    fun packageForMd5(md5: String): String?

    /** Packages that handle the HOME intent (launchers). */
    fun launcherPackages(): Set<String>
}

/** ACTIVITY_RESUMED events between two timestamps. Android implementation: [app.screensort.platform.AndroidUsageEventSource]. */
fun interface UsageEventSource {
    fun resumedEvents(fromMs: Long, toMs: Long): List<AppEvent>
}

enum class DetectionMethod { FILENAME_LABEL, FILENAME_PACKAGE, FILENAME_HASH, USAGE_STATS, NONE }

/** The answer to "which app was this screenshot taken in?", plus why (for logcat). */
data class Detection(
    val packageName: String?,
    /** Readable app name; null means unknown ("Other"). */
    val appName: String?,
    val method: DetectionMethod,
    val reason: String,
)

/**
 * Detection pipeline from the spec:
 *  a. file name (label, package name or package hash);
 *  b. UsageStats: last resumed app before the screenshot (live screenshots only);
 *  c. package → readable label via [AppDirectory];
 *  d. otherwise unknown → "Other" (decided by [SortDecider]).
 */
class SourceAppResolver(
    private val parser: ScreenshotFilenameParser,
    private val foreground: ForegroundAppResolver,
    private val apps: AppDirectory,
    private val usage: UsageEventSource,
    private val lookbackMs: Long = DEFAULT_LOOKBACK_MS,
) {

    fun detect(displayName: String, screenshotTimeMs: Long, useUsageStats: Boolean): Detection {
        var hashMiss: String? = null
        when (val hint = parser.parse(displayName)) {
            is FilenameHint.AppLabel -> return Detection(
                packageName = apps.packageForLabel(hint.label),
                appName = hint.label,
                method = DetectionMethod.FILENAME_LABEL,
                reason = "file name ends with app name \"${hint.label}\"",
            )

            is FilenameHint.PackageName -> {
                val label = apps.labelFor(hint.packageName)
                return if (label != null) {
                    Detection(hint.packageName, label, DetectionMethod.FILENAME_PACKAGE,
                        "file name ends with package ${hint.packageName}")
                } else {
                    // Not installed (or a dotted label like "Booking.com"): keep the text as the name.
                    Detection(apps.packageForLabel(hint.packageName), hint.packageName,
                        DetectionMethod.FILENAME_PACKAGE,
                        "file name ends with \"${hint.packageName}\" (no installed app by that package)")
                }
            }

            is FilenameHint.PackageHash -> {
                val pkg = apps.packageForMd5(hint.md5)
                if (pkg != null) {
                    return Detection(pkg, apps.labelFor(pkg) ?: pkg, DetectionMethod.FILENAME_HASH,
                        "file name hash ${hint.md5} = md5($pkg)")
                }
                hashMiss = hint.md5
            }

            FilenameHint.None -> Unit
        }

        val noNameReason = if (hashMiss != null) "hash $hashMiss matches no installed app" else "no app in file name"
        if (!useUsageStats) {
            return Detection(null, null, DetectionMethod.NONE, "$noNameReason; usage history not used for this file")
        }

        val events = usage.resumedEvents(screenshotTimeMs - lookbackMs, screenshotTimeMs)
        return when (val r = foreground.resolve(events, screenshotTimeMs, apps.launcherPackages())) {
            is ForegroundResult.App -> {
                val secondsBefore = (screenshotTimeMs - r.resumedAtMs) / 1000
                Detection(r.packageName, apps.labelFor(r.packageName) ?: r.packageName,
                    DetectionMethod.USAGE_STATS,
                    "$noNameReason; ${r.packageName} was resumed ${secondsBefore}s before the screenshot")
            }

            is ForegroundResult.HomeScreen -> Detection(null, null, DetectionMethod.NONE,
                "$noNameReason; home screen (${r.launcherPackage}) was in front")

            is ForegroundResult.NotFound -> Detection(null, null, DetectionMethod.NONE, "$noNameReason; ${r.reason}")
        }
    }

    companion object {
        /**
         * How far back to look for the last ACTIVITY_RESUMED event. The spec suggested about 10 s,
         * but an app that has been open longer than that has no recent RESUME event, so this is
         * much longer. [ForegroundAppResolver] still picks the *latest* event, so stale
         * events don't matter.
         */
        const val DEFAULT_LOOKBACK_MS = 3 * 60 * 60 * 1000L

        fun md5(text: String): String =
            MessageDigest.getInstance("MD5").digest(text.toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
