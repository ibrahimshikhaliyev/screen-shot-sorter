package app.screensort.detection

/** User settings that affect where a screenshot goes. */
data class SortRules(
    val baseFolder: String = FolderNames.DEFAULT_BASE,
    /** Album folder name; [FolderNames.APP_TOKEN] is replaced by the app name, e.g. "[app]-screenshots". */
    val folderPattern: String = FolderNames.DEFAULT_PATTERN,
    /** Key: package name, detected app name or "Other" (any case). Value: app name to use instead. */
    val renames: Map<String, String> = emptyMap(),
    /** Package names, detected app names or "Other" (any case) whose screenshots stay put. */
    val excluded: Set<String> = emptySet(),
)

sealed interface SortDecision {
    /**
     * [appName] is the app after renames ("WhatsApp"). [folderName] is the album folder built from
     * the pattern ("WhatsApp-screenshots").
     */
    data class Move(val appName: String, val folderName: String, val relativePath: String) : SortDecision
    data class Exclude(val matchedRule: String) : SortDecision
}

/** Turns a [Detection] plus the user's [SortRules] into "move to X" or "leave it". Pure Kotlin. */
object SortDecider {

    fun decide(detection: Detection, rules: SortRules): SortDecision {
        val detectedName = detection.appName ?: FolderNames.OTHER
        // Checked in this order: package name, detected name, then "Other" for unknown apps.
        val keys = listOfNotNull(detection.packageName, detection.appName, detectedName)

        rules.excluded.firstOrNull { rule -> keys.any { it.equals(rule.trim(), ignoreCase = true) } }
            ?.let { return SortDecision.Exclude(it) }

        val renamed = keys.firstNotNullOfOrNull { key ->
            rules.renames.entries.firstOrNull { it.key.trim().equals(key, ignoreCase = true) }?.value
        }
        val appName = FolderNames.sanitize(renamed ?: detectedName)
        val folder = FolderNames.applyPattern(rules.folderPattern, appName)
        return SortDecision.Move(appName, folder, FolderNames.relativePath(rules.baseFolder, folder))
    }

    /** Where a screenshot of [appName] belongs under the current rules (used to re-file sorted screenshots). */
    fun targetPath(rules: SortRules, appName: String): String =
        FolderNames.relativePath(rules.baseFolder, FolderNames.applyPattern(rules.folderPattern, FolderNames.sanitize(appName)))
}
