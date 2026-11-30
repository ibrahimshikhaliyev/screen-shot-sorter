package app.screensort.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RenameCodecTest {
    @Test fun roundTrip() {
        val map = mapOf("com.instagram.android" to "Instagram", "Other" to "Misc")
        assertEquals(map, RenameCodec.decode(RenameCodec.encode(map)))
    }

    @Test fun tabsAndNewlinesCannotBreakTheFormat() {
        val decoded = RenameCodec.decode(RenameCodec.encode(mapOf("a\tb" to "c\nd")))
        assertEquals(mapOf("a b" to "c d"), decoded)
    }

    @Test fun blankEntriesAreDropped() {
        assertEquals(emptySet<String>(), RenameCodec.encode(mapOf(" " to "x", "y" to "  ")))
        assertEquals(emptyMap<String, String>(), RenameCodec.decode(setOf("noseparator", "\tvalue", "key\t")))
    }

    @Test fun decodedKeysAreSortedCaseInsensitively() {
        val decoded = RenameCodec.decode(setOf("b\t1", "A\t2", "c\t3"))
        assertEquals(listOf("A", "b", "c"), decoded.keys.toList())
    }
}
