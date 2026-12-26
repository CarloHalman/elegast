package nl.elegast.app.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.AudioStorageScreen
import nl.elegast.app.ExportScreen
import nl.elegast.app.LibraryScreen
import nl.elegast.app.ui.ElegastChip
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Each test shows a control in two states and asserts that nothing around the finger changes size or place. */
@RunWith(AndroidJUnit4::class)
class LayoutShiftTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()

    private fun assertSame(what: String, before: DpRect, after: DpRect, checkTop: Boolean = true, checkSize: Boolean = true) {
        assertEquals("$what: left", before.left.value, after.left.value, 0.1f)
        if (checkTop) assertEquals("$what: top", before.top.value, after.top.value, 0.1f)
        if (!checkSize) return
        assertEquals("$what: width", before.width.value, after.width.value, 0.1f)
        assertEquals("$what: height", before.height.value, after.height.value, 0.1f)
    }

    @Test fun aChipKeepsItsWidthWhenItIsPicked() {
        var on by mutableStateOf(false)
        rule.setScreen { Row { ElegastChip("home", on, {}) } }
        val chip = hasText("home") and hasClickAction()
        val before = rule.onNode(chip).getBoundsInRoot()
        on = true
        rule.waitForIdle()
        assertSame("chip", before, rule.onNode(chip).getBoundsInRoot())
    }

    @Test fun aLibraryRowKeepsItsTitleWidthWhenSelectingStarts() {
        val long = "A very long title that never fits on one line of a small phone screen at all"
        fake.setNotes(testNote("n1", long), testNote("n2", "Second"))
        rule.setScreen { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) }
        rule.waitForIdle()
        val before = rule.onNodeWithText(long).getBoundsInRoot()
        rule.onNodeWithText(long).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertExists()
        assertSame("title", before, rule.onNodeWithText(long).getBoundsInRoot(), checkTop = false)
    }

    @Test fun theAudioStorageBarAndFieldsStayPutWhileTyping() {
        fake.setKeptBytes(3L * 1024 * 1024 * 1024)
        rule.setScreen { AudioStorageScreen(fake) {} }
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        val firstField = fields[0].getBoundsInRoot()
        val secondField = fields[1].getBoundsInRoot()
        val saved = rule.onNodeWithText("All changes saved").getBoundsInRoot()

        fields[0].performTextReplacement("1")
        rule.waitForIdle()
        rule.onNodeWithText("Deletes about", substring = true).assertExists()
        assertSame("message with a detail line", saved, rule.onNodeWithText("Unsaved changes").getBoundsInRoot(), checkTop = true, checkSize = false)
        assertSame("first field", firstField, fields[0].getBoundsInRoot())
        assertSame("second field", secondField, fields[1].getBoundsInRoot())

        fields[0].performTextReplacement("abc")
        rule.waitForIdle()
        assertSame("message with a wrong value", saved, rule.onNodeWithText("Fix the fields above").getBoundsInRoot(), checkTop = true, checkSize = false)
        assertSame("second field with an error", secondField, fields[1].getBoundsInRoot())
    }

    @Test fun theMassExportRowsKeepTheirPlaceWhenTagsAndLanguagesArrive() {
        rule.setScreen { ExportScreen(fake, null, onBack = {}, onMessage = {}) }
        rule.waitForIdle()
        val mode = rule.onNodeWithText("Mode").getBoundsInRoot()
        val language = rule.onNodeWithText("Language").getBoundsInRoot()
        val include = rule.onNodeWithText("INCLUDE").getBoundsInRoot()
        fake.setTags(testTag("a", "home", noteCount = 2), testTag("b", "work", noteCount = 1))
        fake.setNotes(testNote("n1", "First"), testNote("n2", "Second", language = "nl"))
        rule.waitForIdle()
        rule.onNodeWithText("home").assertExists()
        assertSame("mode row", mode, rule.onNodeWithText("Mode").getBoundsInRoot())
        assertSame("language row", language, rule.onNodeWithText("Language").getBoundsInRoot())
        assertSame("include section", include, rule.onNodeWithText("INCLUDE").getBoundsInRoot())
    }

    @Test fun theIncludeSectionOfOneNoteStaysWhenTheNoteArrives() {
        rule.setScreen { ExportScreen(fake, listOf("n1"), onBack = {}, onMessage = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("Loading").assertExists()
        val include = rule.onNodeWithText("INCLUDE").getBoundsInRoot()
        val markdown = rule.onNodeWithText("One .md file").getBoundsInRoot()
        val audio = rule.onNodeWithText("This note has audio").getBoundsInRoot()
        fake.setNotes(testNote("n1", "Call the plumber"))
        rule.waitForIdle()
        rule.onNodeWithText("Call the plumber").assertExists()
        assertSame("include section", include, rule.onNodeWithText("INCLUDE").getBoundsInRoot())
        assertSame("markdown line", markdown, rule.onNodeWithText("One .md file").getBoundsInRoot())
        assertSame("audio line", audio, rule.onNodeWithText("This note has audio").getBoundsInRoot())
    }
}
