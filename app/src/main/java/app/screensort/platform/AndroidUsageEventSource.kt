package app.screensort.platform

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import app.screensort.L
import app.screensort.detection.AppEvent
import app.screensort.detection.UsageEventSource

/**
 * Reads ACTIVITY_RESUMED events from UsageStatsManager. Requires Usage access
 * (PACKAGE_USAGE_STATS). Without it the system returns no events, and detection falls back
 * to "Other".
 */
class AndroidUsageEventSource(private val context: Context) : UsageEventSource {

    override fun resumedEvents(fromMs: Long, toMs: Long): List<AppEvent> {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val events = try {
            usm.queryEvents(fromMs, toMs + 1) // end is exclusive
        } catch (e: SecurityException) {
            L.w("Usage access denied: ${e.message}")
            return emptyList()
        } ?: return emptyList()

        val out = ArrayList<AppEvent>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                out += AppEvent(event.packageName, event.timeStamp)
            }
        }
        return out
    }
}
