package app.screensort.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceAppResolverTest {

    /** Fake PackageManager: package → label. */
    private class FakeApps(private val apps: Map<String, String>, private val launchers: Set<String> = emptySet()) : AppDirectory {
        override fun labelFor(packageName: String) = apps[packageName]
        override fun packageForLabel(label: String) = apps.entries.firstOrNull { it.value.equals(label, true) }?.key
        override fun packageForMd5(md5: String) = apps.keys.firstOrNull { SourceAppResolver.md5(it) == md5 }
        override fun launcherPackages() = launchers
    }

    private class FakeUsage(var events: List<AppEvent> = emptyList()) : UsageEventSource {
        var calls = 0
        var lastWindow: Pair<Long, Long>? = null
        override fun resumedEvents(fromMs: Long, toMs: Long): List<AppEvent> {
            calls++
            lastWindow = fromMs to toMs
            return events.filter { it.timestampMs in fromMs..toMs }
        }
    }

    private val installed = FakeApps(
        mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.android.chrome" to "Chrome",
            "org.telegram.messenger" to "Telegram",
            "com.sec.android.app.launcher" to "One UI Home",
        ),
        launchers = setOf("com.sec.android.app.launcher"),
    )
    private val t = 1_800_000_000_000L

    private fun resolver(usage: FakeUsage, apps: AppDirectory = installed) = SourceAppResolver(
        ScreenshotFilenameParser(),
        ForegroundAppResolver(ForegroundAppResolver.DEFAULT_IGNORED + "app.screensort"),
        apps,
        usage,
    )

    @Test fun samsungLabelFindsPackageAndSkipsUsageStats() {
        val usage = FakeUsage()
        val d = resolver(usage).detect("Screenshot_20261127_143000_WhatsApp.jpg", t, useUsageStats = true)
        assertEquals(DetectionMethod.FILENAME_LABEL, d.method)
        assertEquals("WhatsApp", d.appName)
        assertEquals("com.whatsapp", d.packageName)
        assertEquals(0, usage.calls)
    }

    @Test fun labelOfAppNotInstalledIsStillUsed() {
        val d = resolver(FakeUsage()).detect("Screenshot_20261127_143000_Signal.jpg", t, true)
        assertEquals("Signal", d.appName)
        assertNull(d.packageName)
    }

    @Test fun xiaomiPackageBecomesLabel() {
        val d = resolver(FakeUsage()).detect("Screenshot_2026-11-27-14-30-00-123_com.android.chrome.jpg", t, true)
        assertEquals(DetectionMethod.FILENAME_PACKAGE, d.method)
        assertEquals("Chrome", d.appName)
        assertEquals("com.android.chrome", d.packageName)
    }

    @Test fun uninstalledPackageKeepsPackageText() {
        val d = resolver(FakeUsage()).detect("Screenshot_2026-11-27-14-30-00-123_com.zhiliaoapp.musically.jpg", t, true)
        assertEquals("com.zhiliaoapp.musically", d.appName)
        assertNull(d.packageName)
    }

    @Test fun colorOsHashMatchesInstalledPackage() {
        // md5("com.whatsapp"), computed independently with `md5 -s com.whatsapp`.
        assertEquals("6012fa4d4ddec268fc5c7112cbb265e7", SourceAppResolver.md5("com.whatsapp"))
        val d = resolver(FakeUsage()).detect("Screenshot_2026-11-27-14-30-00-12_6012fa4d4ddec268fc5c7112cbb265e7.jpg", t, true)
        assertEquals(DetectionMethod.FILENAME_HASH, d.method)
        assertEquals("WhatsApp", d.appName)
    }

    @Test fun unknownHashFallsBackToUsageStats() {
        val usage = FakeUsage(listOf(AppEvent("org.telegram.messenger", t - 3000)))
        val d = resolver(usage).detect("Screenshot_2026-11-27-14-30-00-12_ffffffffffffffffffffffffffffffff.jpg", t, true)
        assertEquals(DetectionMethod.USAGE_STATS, d.method)
        assertEquals("Telegram", d.appName)
        assertTrue(d.reason.contains("matches no installed app"))
    }

    @Test fun pixelNameUsesUsageStats() {
        val usage = FakeUsage(listOf(AppEvent("com.android.chrome", t - 90_000), AppEvent("com.android.systemui", t - 200)))
        val d = resolver(usage).detect("Screenshot_20261127-143000.png", t, useUsageStats = true)
        assertEquals(DetectionMethod.USAGE_STATS, d.method)
        assertEquals("com.android.chrome", d.packageName)
        assertEquals("Chrome", d.appName)
        assertEquals(t - SourceAppResolver.DEFAULT_LOOKBACK_MS to t, usage.lastWindow)
    }

    @Test fun usagePackageWithoutLabelUsesPackageName() {
        val usage = FakeUsage(listOf(AppEvent("com.hidden.app", t - 1000)))
        val d = resolver(usage).detect("Screenshot_20261127-143000.png", t, true)
        assertEquals("com.hidden.app", d.appName)
    }

    @Test fun homeScreenIsUnknown() {
        val usage = FakeUsage(listOf(AppEvent("com.whatsapp", t - 30_000), AppEvent("com.sec.android.app.launcher", t - 2000)))
        val d = resolver(usage).detect("Screenshot_20261127-143000.png", t, true)
        assertEquals(DetectionMethod.NONE, d.method)
        assertNull(d.appName)
        assertTrue(d.reason.contains("home screen"))
    }

    @Test fun existingScreenshotsDoNotUseUsageStats() {
        val usage = FakeUsage(listOf(AppEvent("com.whatsapp", t - 1000)))
        val d = resolver(usage).detect("Screenshot_20261127-143000.png", t, useUsageStats = false)
        assertEquals(DetectionMethod.NONE, d.method)
        assertNull(d.appName)
        assertEquals(0, usage.calls)
    }

    @Test fun nothingFound() {
        val d = resolver(FakeUsage()).detect("Screenshot_20261127-143000.png", t, true)
        assertEquals(DetectionMethod.NONE, d.method)
        assertNull(d.appName)
    }
}
