package app.screensort.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.screensort.L
import app.screensort.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restarts the service after a reboot, and after the app is updated (an `adb install -r`
 * kills the running service). Both broadcasts are among the few that may still start a foreground
 * service from the background on Android 12+.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (context.container.settings.current().enabled) {
                    SortingService.start(context, action.substringAfterLast('.'))
                } else {
                    L.i("$action: sorting is off, not starting the service")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
