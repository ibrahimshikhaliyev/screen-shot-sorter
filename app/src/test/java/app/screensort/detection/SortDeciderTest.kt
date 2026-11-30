package app.screensort.detection

import org.junit.Assert.assertEquals
import org.junit.Test

class SortDeciderTest {
    private val whatsApp = Detection("com.whatsapp", "WhatsApp", DetectionMethod.USAGE_STATS, "")
    private val samsungLabelOnly = Detection(null, "Instagram", DetectionMethod.FILENAME_LABEL, "")
    private val unknown = Detection(null, null, DetectionMethod.NONE, "")

    private fun move(d: Detection, rules: SortRules) = SortDecider.decide(d, rules) as SortDecision.Move

    @Test fun movesToAppFolderWithDefaultPattern() {
        assertEquals(
            SortDecision.Move("WhatsApp", "WhatsApp-screenshots", "Pictures/Screenshots/WhatsApp-screenshots/"),
            SortDecider.decide(whatsApp, SortRules()),
        )
    }

    @Test fun plainAppNamePattern() {
        assertEquals("Pictures/Screenshots/WhatsApp/", move(whatsApp, SortRules(folderPattern = "[app]")).relativePath)
    }

    @Test fun customPattern() {
        val m = move(whatsApp, SortRules(folderPattern = "Screens - [APP]"))
        assertEquals("WhatsApp", m.appName)
        assertEquals("Screens - WhatsApp", m.folderName)
    }

    @Test fun unknownGoesToOther() {
        assertEquals(
            SortDecision.Move("Other", "Other-screenshots", "Pictures/Screenshots/Other-screenshots/"),
            SortDecider.decide(unknown, SortRules()),
        )
    }

    @Test fun customBaseFolder() {
        assertEquals("DCIM/Screens/WhatsApp-screenshots/", move(whatsApp, SortRules(baseFolder = "/DCIM/Screens/")).relativePath)
    }

    @Test fun renameByPackageName() {
        val m = move(whatsApp, SortRules(renames = mapOf("com.whatsapp" to "Chats")))
        assertEquals("Chats", m.appName)
        assertEquals("Chats-screenshots", m.folderName)
    }

    @Test fun renameByDetectedNameIgnoringCase() {
        assertEquals("Insta", move(samsungLabelOnly, SortRules(renames = mapOf("instagram" to "Insta"))).appName)
    }

    @Test fun packageRenameWinsOverLabelRename() {
        val rules = SortRules(renames = mapOf("WhatsApp" to "ByLabel", "com.whatsapp" to "ByPackage"))
        assertEquals("ByPackage", move(whatsApp, rules).appName)
    }

    @Test fun renameOther() {
        assertEquals("Pictures/Screenshots/Unsorted-screenshots/", move(unknown, SortRules(renames = mapOf("Other" to "Unsorted"))).relativePath)
    }

    @Test fun renamedValueIsSanitized() {
        assertEquals("Chats Work", move(whatsApp, SortRules(renames = mapOf("com.whatsapp" to "Chats/Work"))).appName)
    }

    @Test fun excludeByPackageOrLabel() {
        assertEquals(SortDecision.Exclude("com.whatsapp"), SortDecider.decide(whatsApp, SortRules(excluded = setOf("com.whatsapp"))))
        assertEquals(SortDecision.Exclude("whatsapp"), SortDecider.decide(whatsApp, SortRules(excluded = setOf("whatsapp"))))
        assertEquals(SortDecision.Exclude("Other"), SortDecider.decide(unknown, SortRules(excluded = setOf("Other"))))
    }

    @Test fun exclusionWinsOverRename() {
        val rules = SortRules(renames = mapOf("com.whatsapp" to "Chats"), excluded = setOf("com.whatsapp"))
        assertEquals(SortDecision.Exclude("com.whatsapp"), SortDecider.decide(whatsApp, rules))
    }

    @Test fun targetPathMatchesDecide() {
        val rules = SortRules(baseFolder = "DCIM/Shots", folderPattern = "[app] shots")
        assertEquals(move(whatsApp, rules).relativePath, SortDecider.targetPath(rules, "WhatsApp"))
        assertEquals("DCIM/Shots/WhatsApp shots/", SortDecider.targetPath(rules, "WhatsApp"))
    }
}
