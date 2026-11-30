package app.screensort.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundAppResolverTest {
    private val self = "app.screensort"
    private val resolver = ForegroundAppResolver(ForegroundAppResolver.DEFAULT_IGNORED + self)
    private val launchers = setOf("com.sec.android.app.launcher")
    private val t = 1_800_000_000_000L // screenshot time

    private fun ev(pkg: String, secondsBefore: Double) = AppEvent(pkg, t - (secondsBefore * 1000).toLong())

    @Test fun picksMostRecentResumedApp() {
        val events = listOf(ev("com.android.chrome", 60.0), ev("com.whatsapp", 4.0))
        assertEquals(ForegroundResult.App("com.whatsapp", t - 4000), resolver.resolve(events, t, launchers))
    }

    @Test fun appOpenForLongTimeStillFound() {
        // No event in the last 10 s: the app has simply been open for 25 minutes.
        val events = listOf(ev("com.sec.android.app.launcher", 1600.0), ev("org.telegram.messenger", 1500.0))
        assertEquals(ForegroundResult.App("org.telegram.messenger", t - 1_500_000), resolver.resolve(events, t, launchers))
    }

    @Test fun skipsSystemUiAndScreenshotTools() {
        val events = listOf(
            ev("com.whatsapp", 8.0),
            ev("com.android.systemui", 0.5),
            ev("com.samsung.android.app.smartcapture", 0.2),
        )
        assertEquals(ForegroundResult.App("com.whatsapp", t - 8000), resolver.resolve(events, t, launchers))
    }

    @Test fun skipsThisApp() {
        val events = listOf(ev("com.android.chrome", 30.0), ev(self, 2.0))
        assertEquals(ForegroundResult.App("com.android.chrome", t - 30_000), resolver.resolve(events, t, launchers))
    }

    @Test fun ignoresEventsAfterScreenshot() {
        val events = listOf(ev("com.whatsapp", 5.0), AppEvent("com.android.chrome", t + 1500))
        assertEquals(ForegroundResult.App("com.whatsapp", t - 5000), resolver.resolve(events, t, launchers))
    }

    @Test fun eventExactlyAtScreenshotTimeCounts() {
        val events = listOf(ev("com.whatsapp", 5.0), AppEvent("com.android.chrome", t))
        assertEquals(ForegroundResult.App("com.android.chrome", t), resolver.resolve(events, t, launchers))
    }

    @Test fun launcherInFrontMeansHomeScreen() {
        val events = listOf(ev("com.whatsapp", 20.0), ev("com.sec.android.app.launcher", 3.0))
        assertEquals(
            ForegroundResult.HomeScreen("com.sec.android.app.launcher"),
            resolver.resolve(events, t, launchers),
        )
    }

    @Test fun appAfterLauncherWins() {
        val events = listOf(ev("com.sec.android.app.launcher", 10.0), ev("com.instagram.android", 6.0))
        assertEquals(ForegroundResult.App("com.instagram.android", t - 6000), resolver.resolve(events, t, launchers))
    }

    @Test fun unorderedInputIsHandled() {
        val events = listOf(ev("com.whatsapp", 1.0), ev("com.android.chrome", 50.0))
        assertEquals(ForegroundResult.App("com.whatsapp", t - 1000), resolver.resolve(events, t, launchers))
    }

    @Test fun noEvents() {
        val r = resolver.resolve(emptyList(), t, launchers)
        assertTrue(r is ForegroundResult.NotFound)
        assertTrue((r as ForegroundResult.NotFound).reason.contains("Usage access"))
    }

    @Test fun onlyIgnoredEvents() {
        val r = resolver.resolve(listOf(ev("com.android.systemui", 1.0)), t, launchers)
        assertTrue(r is ForegroundResult.NotFound)
    }
}
