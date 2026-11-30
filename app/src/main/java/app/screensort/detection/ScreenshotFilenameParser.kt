package app.screensort.detection

/** What a screenshot's file name says about the app it was taken in. */
sealed interface FilenameHint {
    /** A readable app name, e.g. Samsung's `Screenshot_20261127_143000_WhatsApp.jpg`. */
    data class AppLabel(val label: String) : FilenameHint

    /**
     * Something shaped like a package name, e.g. MIUI's
     * `Screenshot_2026-11-27-14-30-00-123_com.whatsapp.jpg`. It can also be a label that
     * contains dots ("Booking.com"); [SourceAppResolver] tells the two apart.
     */
    data class PackageName(val packageName: String) : FilenameHint

    /**
     * 32 hex characters, which ColorOS/OxygenOS/realme append. It is believed to be the MD5 of
     * the package name; [SourceAppResolver] checks that against installed apps.
     */
    data class PackageHash(val md5: String) : FilenameHint

    /** The name has no app information (AOSP/Pixel style) or is not a screenshot name at all. */
    data object None : FilenameHint
}

/**
 * Extracts the source app from screenshot file names. Pure Kotlin, no Android dependencies.
 *
 * The parser expects `Screenshot` + separator + one or more timestamp tokens, then an optional
 * suffix, with `_` between them:
 *
 * | OEM                 | Example                                                    | Result        |
 * |---------------------|------------------------------------------------------------|---------------|
 * | Samsung (One UI 2+) | `Screenshot_20261127_143000_WhatsApp.jpg`                  | AppLabel      |
 * | Samsung (Android 9) | `Screenshot_20190815-143000_Chrome.jpg`                    | AppLabel      |
 * | Xiaomi (MIUI/HyperOS)| `Screenshot_2026-11-27-14-30-00-123_com.whatsapp.jpg`     | PackageName   |
 * | Huawei (EMUI)       | `Screenshot_20261127_143000_com.tencent.mm.jpg`            | PackageName   |
 * | OPPO/OnePlus/realme | `Screenshot_2026-11-27-14-30-00-12_965bbf4d…5773a4.jpg`    | PackageHash   |
 * | Pixel / AOSP        | `Screenshot_20261127-143000.png`                           | None          |
 */
class ScreenshotFilenameParser {

    fun parse(displayName: String): FilenameHint {
        var name = displayName.trim()
        name = EXTENSION.replace(name, "")
        // Strip copy markers repeatedly: "… (1)", "…(2)", "…~2" (edited copies on Pixel).
        while (true) {
            val stripped = COPY_SUFFIX.replace(name, "")
            if (stripped == name) break
            name = stripped
        }

        val prefix = PREFIX.find(name) ?: return FilenameHint.None
        val tokens = name.substring(prefix.range.last + 1).split('_')

        var timestampTokens = 0
        while (timestampTokens < tokens.size && TIMESTAMP_TOKEN.matches(tokens[timestampTokens])) {
            timestampTokens++
        }
        // Without a timestamp this is not a format we know (e.g. "Screenshot 2026-11-27 at 14.30.00"
        // from a Mac), so don't guess.
        if (timestampTokens == 0) return FilenameHint.None

        val suffix = tokens.drop(timestampTokens).joinToString("_").trim()
        return classify(suffix)
    }

    private fun classify(suffix: String): FilenameHint = when {
        suffix.isEmpty() -> FilenameHint.None
        MD5_HEX.matches(suffix) -> FilenameHint.PackageHash(suffix.lowercase())
        PACKAGE_NAME.matches(suffix) -> FilenameHint.PackageName(suffix)
        else -> FilenameHint.AppLabel(suffix)
    }

    private companion object {
        val EXTENSION = Regex("""\.(jpe?g|png|webp|heic|heif|gif|bmp)$""", RegexOption.IGNORE_CASE)
        val COPY_SUFFIX = Regex("""(\s*\(\d+\)|~\d+)$""")
        val PREFIX = Regex("""^screenshots?[ _-]+""", RegexOption.IGNORE_CASE)
        /** Digits plus the separators OEMs put inside dates and times. */
        val TIMESTAMP_TOKEN = Regex("""^\d[\d.\- ]*$""")
        val MD5_HEX = Regex("""^[0-9a-fA-F]{32}$""")
        val PACKAGE_NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")
    }
}
