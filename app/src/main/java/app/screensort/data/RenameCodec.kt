package app.screensort.data

/** Stores the rename map in a DataStore string set as "key<TAB>value" entries. Pure Kotlin. */
object RenameCodec {
    private const val SEP = '\t'

    fun clean(text: String): String = text.replace(Regex("[\\t\\r\\n]"), " ").trim()

    fun encode(map: Map<String, String>): Set<String> =
        map.entries
            .map { clean(it.key) to clean(it.value) }
            .filter { (k, v) -> k.isNotEmpty() && v.isNotEmpty() }
            .map { (k, v) -> "$k$SEP$v" }
            .toSet()

    /** Sorted by key, case-insensitively, for display. */
    fun decode(set: Set<String>): Map<String, String> =
        set.mapNotNull { entry ->
            val i = entry.indexOf(SEP)
            if (i <= 0 || i == entry.lastIndex) null else entry.substring(0, i) to entry.substring(i + 1)
        }.toMap().toSortedMap(String.CASE_INSENSITIVE_ORDER)
}
