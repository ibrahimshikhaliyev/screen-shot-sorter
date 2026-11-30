package app.screensort.detection

import app.screensort.detection.FilenameHint.AppLabel
import app.screensort.detection.FilenameHint.None
import app.screensort.detection.FilenameHint.PackageHash
import app.screensort.detection.FilenameHint.PackageName
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotFilenameParserTest {
    private val parser = ScreenshotFilenameParser()
    private fun parse(name: String) = parser.parse(name)

    @Test fun samsungOneUi() {
        assertEquals(AppLabel("WhatsApp"), parse("Screenshot_20261127_143000_WhatsApp.jpg"))
        assertEquals(AppLabel("Chrome"), parse("Screenshot_20261127_143000_Chrome.png"))
    }

    @Test fun samsungLabelWithSpaces() {
        assertEquals(AppLabel("Samsung Internet"), parse("Screenshot_20261127_143000_Samsung Internet.jpg"))
        assertEquals(AppLabel("One UI Home"), parse("Screenshot_20261127_143000_One UI Home.jpg"))
    }

    @Test fun samsungLabelWithUnderscoreAndNonLatin() {
        assertEquals(AppLabel("My_App"), parse("Screenshot_20261127_143000_My_App.jpg"))
        assertEquals(AppLabel("Настройки"), parse("Screenshot_20261127_143000_Настройки.jpg"))
    }

    @Test fun labelStartingWithDigitIsNotTimestamp() {
        assertEquals(AppLabel("2GIS"), parse("Screenshot_20261127_143000_2GIS.jpg"))
        assertEquals(AppLabel("9GAG"), parse("Screenshot_20261127_143000_9GAG.jpg"))
    }

    @Test fun samsungAndroid9DashFormat() {
        assertEquals(AppLabel("Chrome"), parse("Screenshot_20190815-143000_Chrome.jpg"))
    }

    @Test fun copyMarkersAreIgnored() {
        assertEquals(AppLabel("WhatsApp"), parse("Screenshot_20261127_143000_WhatsApp (1).jpg"))
        assertEquals(AppLabel("WhatsApp"), parse("Screenshot_20261127_143000_WhatsApp(2).jpg"))
        assertEquals(None, parse("Screenshot_20261127-143000~2.png"))
    }

    @Test fun xiaomiPackageName() {
        assertEquals(PackageName("com.whatsapp"), parse("Screenshot_2026-11-27-14-30-00-123_com.whatsapp.jpg"))
        assertEquals(PackageName("com.android.chrome"), parse("Screenshot_2026-11-27-14-30-00-123_com.android.chrome.jpg"))
    }

    @Test fun huaweiPackageName() {
        assertEquals(PackageName("com.tencent.mm"), parse("Screenshot_20261127_143000_com.tencent.mm.jpg"))
    }

    @Test fun colorOsHash() {
        assertEquals(
            PackageHash("965bbf4d18d205f782c6b8409c5773a4"),
            parse("Screenshot_2022-01-24-20-14-29-03_965bbf4d18d205f782c6b8409c5773a4.jpg"),
        )
        // Uppercase hex is normalised.
        assertEquals(
            PackageHash("6012fa4d4ddec268fc5c7112cbb265e7"),
            parse("Screenshot_2026-11-27-14-30-00-12_6012FA4D4DDEC268FC5C7112CBB265E7.jpg"),
        )
    }

    @Test fun pixelAndAospHaveNoApp() {
        assertEquals(None, parse("Screenshot_20261127-143000.png"))
        assertEquals(None, parse("Screenshot_20261127-143000_2.png")) // secondary display id
        assertEquals(None, parse("Screenshot_2026-11-27-14-30-00.png"))
    }

    @Test fun caseAndSeparatorVariants() {
        assertEquals(AppLabel("Telegram"), parse("screenshot_20261127_143000_Telegram.JPG"))
        assertEquals(AppLabel("Telegram"), parse("Screenshots_20261127_143000_Telegram.webp"))
        assertEquals(AppLabel("Telegram"), parse("Screenshot-20261127_143000_Telegram.jpg"))
    }

    @Test fun dottedLabelLooksLikePackage() {
        // Resolved by SourceAppResolver: not installed as a package → used as the name.
        assertEquals(PackageName("Booking.com"), parse("Screenshot_20261127_143000_Booking.com.jpg"))
    }

    @Test fun nonScreenshotNames() {
        assertEquals(None, parse("IMG_20261127_143000.jpg"))
        assertEquals(None, parse("Screenshot 2026-11-27 at 14.30.00.png")) // macOS
        assertEquals(None, parse("Screenshot.png"))
        assertEquals(None, parse(""))
    }

    @Test fun nameWithoutExtension() {
        assertEquals(AppLabel("WhatsApp"), parse("Screenshot_20261127_143000_WhatsApp"))
    }
}
