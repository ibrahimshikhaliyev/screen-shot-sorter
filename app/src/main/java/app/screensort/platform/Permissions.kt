package app.screensort.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import app.screensort.L

/**
 * The four things the setup screen asks for. Each is explained in AndroidManifest.xml next to its
 * `<uses-permission>`.
 */
data class PermissionState(
    /** MANAGE_EXTERNAL_STORAGE: needed to move other apps' screenshots. Without it nothing works. */
    val allFilesAccess: Boolean = false,
    /** PACKAGE_USAGE_STATS: needed to work out the app when the file name doesn't say. */
    val usageAccess: Boolean = false,
    /** POST_NOTIFICATIONS: shows the foreground service notification. */
    val notifications: Boolean = false,
    /** Battery optimisation off, so the OS doesn't kill the background service. */
    val batteryUnrestricted: Boolean = false,
    /** SYSTEM_ALERT_WINDOW: draws the album list over other apps. Only needed for "Ask which album", so not in [allGranted]. */
    val overlay: Boolean = false,
) {
    val allGranted: Boolean get() = allFilesAccess && usageAccess && notifications && batteryUnrestricted
}

object Permissions {

    fun state(context: Context) = PermissionState(
        allFilesAccess = hasAllFilesAccess(),
        usageAccess = hasUsageAccess(context),
        notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName),
        overlay = canDrawOverlays(context),
    )

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** "Display over other apps", for the album list shown after a screenshot. */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** Usage access is an app-op, not a runtime permission. MODE_DEFAULT means "use the permission state". */
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION") // deprecated in API 37 only; it's the right call on Android 11–16
        val mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    // Each list is tried in order: the app-specific page first, the generic list if the OEM lacks it.

    fun allFilesAccessIntents(context: Context) = listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri(context)),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    )

    fun usageAccessIntents(context: Context) = listOf(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, packageUri(context)),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )

    fun overlayIntents(context: Context) = listOf(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(context)),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
    )

    fun notificationSettingsIntents(context: Context) = listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
    )

    /** The direct "Allow?" dialog. Play policy restricts it, but this app is sideloaded. */
    @SuppressLint("BatteryLife")
    fun batteryOptimizationIntents(context: Context) = listOf(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(context)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)
}

/** Starts the first intent that resolves; logs if none do. */
fun Context.startFirstAvailable(intents: List<Intent>) {
    for (intent in intents) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            L.d("No activity for ${intent.action} ${intent.data ?: ""}, trying next")
        } catch (e: SecurityException) {
            L.w("Not allowed to open ${intent.action}", e)
        }
    }
    L.w("None of ${intents.map { it.action }} could be opened")
}
