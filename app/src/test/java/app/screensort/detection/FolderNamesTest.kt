package app.screensort.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderNamesTest {

    @Test fun sanitizeKeepsNormalNames() {
        assertEquals("WhatsApp", FolderNames.sanitize("WhatsApp"))
        assertEquals("Samsung Internet", FolderNames.sanitize("Samsung Internet"))
        assertEquals("Настройки", FolderNames.sanitize("Настройки"))
        assertEquals("AT&T Mail", FolderNames.sanitize("AT&T Mail"))
    }

    @Test fun sanitizeRemovesPathAndReservedCharacters() {
        assertEquals("Files by Google", FolderNames.sanitize("Files/by\\Google"))
        assertEquals("Q A", FolderNames.sanitize("Q:A?"))
        assertEquals("a b", FolderNames.sanitize("a\t\nb"))
        assertEquals("Ticket", FolderNames.sanitize("<Ticket>|*\""))
    }

    @Test fun sanitizeRemovesEmojiAndInvisibleCharacters() {
        assertEquals("Telegram", FolderNames.sanitize("Telegram ✈️"))
        assertEquals("Party", FolderNames.sanitize("🎉 Party")) // 🎉
        assertEquals("ab", FolderNames.sanitize("a‍b")) // zero-width joiner
    }

    @Test fun sanitizeNeverProducesHiddenOrEmptyFolders() {
        assertEquals("hidden", FolderNames.sanitize(".hidden"))
        assertEquals("Other", FolderNames.sanitize(".."))
        assertEquals("Other", FolderNames.sanitize("   "))
        assertEquals("Other", FolderNames.sanitize("😀"))
        assertEquals("x", FolderNames.sanitize("", fallback = "x"))
    }

    @Test fun sanitizeCapsLength() {
        val long = "A".repeat(200)
        assertEquals(60, FolderNames.sanitize(long).length)
    }

    @Test fun albumFolderIsTheFirstFolderBelowBase() {
        val base = "Pictures/Screenshots"
        assertEquals("WhatsApp-screenshots", FolderNames.albumFolder("Pictures/Screenshots/WhatsApp-screenshots/", base))
        assertEquals("Recipes", FolderNames.albumFolder("pictures/screenshots/Recipes/old/", base))
        assertEquals("Recipes", FolderNames.albumFolder("/Pictures/Screenshots/Recipes", base))
    }

    @Test fun albumFolderIsNullOutsideAnAlbum() {
        val base = "Pictures/Screenshots"
        assertNull(FolderNames.albumFolder("Pictures/Screenshots/", base))
        assertNull(FolderNames.albumFolder("Pictures/Screenshots/Screenshots/", base))
        assertNull(FolderNames.albumFolder("DCIM/Screenshots/WhatsApp/", base))
        assertNull(FolderNames.albumFolder("Pictures/ScreenshotsOld/WhatsApp/", base))
        assertNull(FolderNames.albumFolder(null, base))
    }

    @Test fun appFromFolderReversesThePattern() {
        assertEquals("Chrome", FolderNames.appFromFolder("[app]-screenshots", "Chrome-screenshots"))
        assertEquals("Chrome", FolderNames.appFromFolder("[app]-screenshots", "Chrome-Screenshots"))
        assertEquals("WhatsApp", FolderNames.appFromFolder("Screens - [app]", "Screens - WhatsApp"))
        assertEquals("Recipes", FolderNames.appFromFolder("[app]", "Recipes"))
        assertEquals("Chrome", FolderNames.appFromFolder("no token", "Chrome-screenshots")) // falls back to the default
    }

    @Test fun appFromFolderIsNullForOtherAlbums() {
        assertNull(FolderNames.appFromFolder("[app]-screenshots", "Recipes"))
        assertNull(FolderNames.appFromFolder("[app]-screenshots", "-screenshots"))
        assertNull(FolderNames.appFromFolder("Screens - [app]", "WhatsApp"))
    }

    @Test fun validateAlbumName() {
        assertNull(FolderNames.validateAlbumName("Recipes"))
        assertNull(FolderNames.validateAlbumName("  Memes 2026 "))
        assertNotNull(FolderNames.validateAlbumName(""))
        assertNotNull(FolderNames.validateAlbumName("  "))
        assertNotNull(FolderNames.validateAlbumName("😀"))
        assertNotNull(FolderNames.validateAlbumName("..."))
        assertNotNull(FolderNames.validateAlbumName("screenshots"))
    }

    @Test fun normalizeBase() {
        assertEquals("Pictures/Screenshots", FolderNames.normalizeBase("/Pictures//Screenshots/ "))
        assertEquals("Pictures/Screenshots", FolderNames.normalizeBase("pictures/Screenshots"))
        assertEquals("DCIM/Shots", FolderNames.normalizeBase("dcim\\Shots"))
        assertEquals(FolderNames.DEFAULT_BASE, FolderNames.normalizeBase("  "))
    }

    @Test fun validateBase() {
        assertNull(FolderNames.validateBase("Pictures/Screenshots"))
        assertNull(FolderNames.validateBase("DCIM/Screenshots"))
        assertNull(FolderNames.validateBase("Pictures"))
        assertNotNull(FolderNames.validateBase("Download/Screenshots"))
        assertNotNull(FolderNames.validateBase("Screenshots"))
        assertNotNull(FolderNames.validateBase(""))
    }

    @Test fun applyPattern() {
        assertEquals("WhatsApp-screenshots", FolderNames.applyPattern(FolderNames.DEFAULT_PATTERN, "WhatsApp"))
        assertEquals("WhatsApp", FolderNames.applyPattern("[app]", "WhatsApp"))
        assertEquals("Shots of WhatsApp", FolderNames.applyPattern("Shots of [App]", "WhatsApp"))
        // Unsafe characters in the pattern are cleaned like any folder name.
        assertEquals("WhatsApp screens", FolderNames.applyPattern("[app]/screens", "WhatsApp"))
        // A pattern without [app] would merge every app into one folder: fall back to the default.
        assertEquals("WhatsApp-screenshots", FolderNames.applyPattern("screens", "WhatsApp"))
    }

    @Test fun validatePattern() {
        assertNull(FolderNames.validatePattern("[app]-screenshots"))
        assertNull(FolderNames.validatePattern("[APP]"))
        assertNotNull(FolderNames.validatePattern("screenshots"))
        assertNotNull(FolderNames.validatePattern(""))
    }

    @Test fun patternFoldersCountAsSorted() {
        assertTrue(FolderNames.isAlreadySorted("Pictures/Screenshots/WhatsApp-screenshots/", "Pictures/Screenshots"))
    }

    @Test fun relativePath() {
        assertEquals("Pictures/Screenshots/WhatsApp/", FolderNames.relativePath("Pictures/Screenshots", "WhatsApp"))
        assertEquals("Pictures/Screenshots/WhatsApp/", FolderNames.relativePath("/Pictures/Screenshots/", "WhatsApp"))
    }

    @Test fun isScreenshot() {
        assertTrue(FolderNames.isScreenshot("DCIM/Screenshots/", "IMG_1.jpg"))
        assertTrue(FolderNames.isScreenshot("Pictures/", "screenshot_2026.png"))
        assertTrue(FolderNames.isScreenshot(null, "SCREENSHOT.png"))
        assertFalse(FolderNames.isScreenshot("DCIM/Camera/", "IMG_1.jpg"))
        assertFalse(FolderNames.isScreenshot(null, null))
    }

    @Test fun isAlreadySorted() {
        val base = "Pictures/Screenshots"
        assertTrue(FolderNames.isAlreadySorted("Pictures/Screenshots/WhatsApp/", base))
        assertTrue(FolderNames.isAlreadySorted("pictures/screenshots/Other/", base))
        assertFalse(FolderNames.isAlreadySorted("Pictures/Screenshots/", base)) // the system folder itself
        assertFalse(FolderNames.isAlreadySorted("DCIM/Screenshots/", base)) // Samsung's system folder
        assertFalse(FolderNames.isAlreadySorted("Pictures/ScreenshotsOld/", base))
        assertFalse(FolderNames.isAlreadySorted(null, base))
        // Base "Pictures": the system "Pictures/Screenshots/" is still unsorted.
        assertFalse(FolderNames.isAlreadySorted("Pictures/Screenshots/", "Pictures"))
        assertTrue(FolderNames.isAlreadySorted("Pictures/WhatsApp/", "Pictures"))
    }

    @Test fun samePath() {
        assertTrue(FolderNames.samePath("Pictures/Screenshots/WhatsApp/", "pictures/screenshots/whatsapp"))
        assertFalse(FolderNames.samePath("Pictures/Screenshots/", "Pictures/Screenshots/WhatsApp/"))
    }
}
