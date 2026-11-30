package app.screensort.detection

/** Folder-name and path rules for where sorted screenshots go. Pure Kotlin. */
object FolderNames {
    const val DEFAULT_BASE = "Pictures/Screenshots"
    const val OTHER = "Other"

    /** Placeholder in the album-name pattern that's replaced by the app name. */
    const val APP_TOKEN = "[app]"
    const val DEFAULT_PATTERN = "[app]-screenshots"
    private const val MAX_LENGTH = 60

    /** MediaStore only accepts images under these top-level folders. */
    private val ALLOWED_ROOTS = listOf("Pictures", "DCIM")
    private const val INVALID_CHARS = "/\\:*?\"<>|"

    /**
     * Turns an app label into a folder name that's safe on FAT/exFAT SD cards and Android's FUSE
     * layer:
     * - removes path and reserved characters, control/format characters and emoji;
     * - collapses whitespace;
     * - trims leading dots, because a dot folder is hidden and the gallery would skip it;
     * - caps the length.
     *
     * Letters in any script are kept, e.g. Cyrillic "Настройки".
     */
    fun sanitize(name: String, fallback: String = OTHER): String {
        val sb = StringBuilder()
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isISOControl(cp) -> sb.append(' ')
                cp < 0x80 && INVALID_CHARS.indexOf(cp.toChar()) >= 0 -> sb.append(' ')
                cp in 0xFE00..0xFE0F -> Unit // emoji variation selectors
                Character.getType(cp).toByte() in DROPPED_TYPES -> Unit
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> sb.append(' ')
                else -> sb.appendCodePoint(cp)
            }
        }
        var result = sb.toString().replace(Regex("\\s+"), " ").trim().trim('.', ' ')
        if (result.codePointCount(0, result.length) > MAX_LENGTH) {
            result = result.substring(0, result.offsetByCodePoints(0, MAX_LENGTH)).trim().trim('.', ' ')
        }
        return result.ifEmpty { fallback }
    }

    private val DROPPED_TYPES = setOf(
        Character.FORMAT, // zero-width joiners, direction marks
        Character.PRIVATE_USE,
        Character.SURROGATE,
        Character.UNASSIGNED,
        Character.OTHER_SYMBOL, // most emoji
    )

    /** "/Pictures//Screenshots/ " → "Pictures/Screenshots". Root casing is fixed ("pictures" → "Pictures"). */
    fun normalizeBase(input: String): String {
        val segments = input.split('/', '\\')
            .map { sanitize(it, fallback = "") }
            .filter { it.isNotEmpty() }
            .toMutableList()
        if (segments.isEmpty()) return DEFAULT_BASE
        ALLOWED_ROOTS.firstOrNull { it.equals(segments[0], ignoreCase = true) }?.let { segments[0] = it }
        return segments.joinToString("/")
    }

    /** Returns an error message for an invalid base folder, or null if it's fine. */
    fun validateBase(input: String): String? {
        if (input.isBlank()) return "Enter a folder, e.g. $DEFAULT_BASE"
        val root = normalizeBase(input).substringBefore('/')
        if (ALLOWED_ROOTS.none { it == root }) {
            return "Must start with Pictures/ or DCIM/ (Android only allows images there)"
        }
        return null
    }

    /**
     * Album folder for [appName]: "[app]-screenshots" + "WhatsApp" → "WhatsApp-screenshots".
     * A pattern without [APP_TOKEN] would put every app in the same folder, so it falls back to
     * the default pattern.
     */
    fun applyPattern(pattern: String, appName: String): String {
        val usable = if (pattern.contains(APP_TOKEN, ignoreCase = true)) pattern else DEFAULT_PATTERN
        return sanitize(usable.replace(APP_TOKEN, appName, ignoreCase = true), fallback = sanitize(appName))
    }

    /**
     * The reverse of [applyPattern], for short labels: "[app]-screenshots" + "Chrome-screenshots"
     * → "Chrome". Null if [folder] doesn't follow the pattern (e.g. an album the user named).
     */
    fun appFromFolder(pattern: String, folder: String): String? {
        val usable = if (pattern.contains(APP_TOKEN, ignoreCase = true)) pattern else DEFAULT_PATTERN
        val at = usable.indexOf(APP_TOKEN, ignoreCase = true)
        val prefix = usable.substring(0, at).trimStart()
        val suffix = usable.substring(at + APP_TOKEN.length).trimEnd()
        if (folder.length <= prefix.length + suffix.length) return null
        if (!folder.startsWith(prefix, ignoreCase = true) || !folder.endsWith(suffix, ignoreCase = true)) return null
        return folder.substring(prefix.length, folder.length - suffix.length).trim().ifEmpty { null }
    }

    /** Returns an error message for an invalid album-name pattern, or null if it's fine. */
    fun validatePattern(input: String): String? =
        if (!input.contains(APP_TOKEN, ignoreCase = true)) "Must contain $APP_TOKEN where the app name goes" else null

    /** MediaStore RELATIVE_PATH for a sorted screenshot, always with a trailing slash. */
    fun relativePath(base: String, folder: String): String = "${normalizeBase(base)}/$folder/"

    /** Screenshot rule from the spec: "Screenshot" anywhere in RELATIVE_PATH or DISPLAY_NAME (any case). */
    fun isScreenshot(relativePath: String?, displayName: String?): Boolean =
        relativePath.orEmpty().contains("screenshot", ignoreCase = true) ||
            displayName.orEmpty().contains("screenshot", ignoreCase = true)

    /**
     * True if [relativePath] is an app subfolder of [base], i.e. ScreenSort already filed it.
     * A child folder literally named "Screenshots" doesn't count. With base "Pictures", the
     * system's own "Pictures/Screenshots/" must still be sorted.
     */
    fun isAlreadySorted(relativePath: String?, base: String): Boolean = albumFolder(relativePath, base) != null

    /**
     * The album [relativePath] is in: the first folder below [base], e.g.
     * "Pictures/Screenshots/WhatsApp-screenshots/" → "WhatsApp-screenshots". Null if it isn't in one.
     * Same rule as [isAlreadySorted]: a child folder named "Screenshots" isn't an album.
     */
    fun albumFolder(relativePath: String?, base: String): String? {
        val path = relativePath.orEmpty().trim('/', ' ')
        val prefix = normalizeBase(base) + "/"
        if (!path.startsWith(prefix, ignoreCase = true)) return null
        val child = path.substring(prefix.length).substringBefore('/')
        return child.takeIf { it.isNotEmpty() && !it.equals("Screenshots", ignoreCase = true) }
    }

    /** Returns an error message for a new album name typed by the user, or null if it's fine. */
    fun validateAlbumName(input: String): String? {
        val clean = sanitize(input, fallback = "")
        return when {
            clean.isEmpty() -> "Enter a name"
            // "<base>/Screenshots/" doesn't count as an album (see albumFolder), so it would be sorted again.
            clean.equals("Screenshots", ignoreCase = true) -> "That name is taken by unsorted screenshots"
            else -> null
        }
    }

    /** Compares two RELATIVE_PATH values ignoring case and surrounding slashes. */
    fun samePath(a: String?, b: String?): Boolean =
        a.orEmpty().trim('/', ' ').equals(b.orEmpty().trim('/', ' '), ignoreCase = true)
}
