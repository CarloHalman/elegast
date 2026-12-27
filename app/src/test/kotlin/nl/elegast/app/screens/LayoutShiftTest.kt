package nl.elegast.app.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult
import nl.elegast.app.DateBox
import nl.elegast.app.ui.Segmented
import org.junit.Assert.assertTrue
import org.robolectric.annotation.Config
import java.time.LocalDate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.AudioStorageScreen
import nl.elegast.app.ExportScreen
import kotlinx.coroutines.CompletableDeferred
import nl.elegast.app.AudioTime
import nl.elegast.app.LibraryScreen
import nl.elegast.app.ModelAddScreen
import nl.elegast.app.ModelScreen
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.app.RecordScreen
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

    @Test fun aChipKeepsItsWidthWhenItIsPicked() {
        var on by mutableStateOf(false)
        rule.setScreen { Row { ElegastChip("home", on, {}) } }
        val chip = hasText("home") and hasClickAction()
        val before = rule.onNode(chip).getBoundsInRoot()
        on = true
        rule.waitForIdle()
        assertSameBounds("chip", before, rule.onNode(chip).getBoundsInRoot())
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
        assertSameBounds("title", before, rule.onNodeWithText(long).getBoundsInRoot())
    }

    @Test fun theAudioStorageBarAndFieldsStayPutWhileTyping() {
        fake.setKeptBytes(3_000_000_000L)
        rule.setScreen { AudioStorageScreen(fake) {} }
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        val firstField = fields[0].getBoundsInRoot()
        val secondField = fields[1].getBoundsInRoot()
        val saved = rule.onNodeWithText("All changes saved").getBoundsInRoot()

        fields[0].performTextReplacement("1")
        rule.waitForIdle()
        rule.onNodeWithText("Deletes about", substring = true).assertExists()
        assertSameBounds("message with a detail line", saved, rule.onNodeWithText("Unsaved changes").getBoundsInRoot(), checkTop = true, checkSize = false)
        assertSameBounds("first field", firstField, fields[0].getBoundsInRoot())
        assertSameBounds("second field", secondField, fields[1].getBoundsInRoot())

        fields[0].performTextReplacement("abc")
        rule.waitForIdle()
        assertSameBounds("message with a wrong value", saved, rule.onNodeWithText("Fix the fields above").getBoundsInRoot(), checkTop = true, checkSize = false)
        assertSameBounds("second field with an error", secondField, fields[1].getBoundsInRoot())
    }

    /**
     * The export screen reads the sizes on a background thread that Compose does not wait for, and it takes the sizes
     * into the rows when that thread is done. Waiting for them here keeps that hand over out of the idling of the rule
     * and out of the measures below: the bounds are taken of the screen as it stands at the end.
     */
    private fun waitForTheSizes() {
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Text \u00b7", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test fun theMassExportRowsKeepTheirPlaceWhenTheLanguagesArrive() {
        rule.setScreen { ExportScreen(fake, null, onBack = {}, onMessage = {}) }
        rule.waitForIdle()
        val mode = rule.onNodeWithText("Mode").getBoundsInRoot()
        val language = rule.onNodeWithText("Language").getBoundsInRoot()
        val include = rule.onNodeWithText("INCLUDE").getBoundsInRoot()
        fake.setNotes(testNote("n1", "First"), testNote("n2", "Second", language = "nl"))
        waitForTheSizes()
        rule.onNodeWithText("Dutch").assertExists()
        assertSameBounds("mode row", mode, rule.onNodeWithText("Mode").getBoundsInRoot())
        assertSameBounds("language row", language, rule.onNodeWithText("Language").getBoundsInRoot())
        assertSameBounds("include section", include, rule.onNodeWithText("INCLUDE").getBoundsInRoot())
    }

    @Test fun theIncludeSectionOfOneNoteStaysWhenTheNoteArrives() {
        rule.setScreen { ExportScreen(fake, listOf("n1"), onBack = {}, onMessage = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("Loading").assertExists()
        val include = rule.onNodeWithText("INCLUDE").getBoundsInRoot()
        val markdown = rule.onNodeWithText("One .md file").getBoundsInRoot()
        val audio = rule.onNodeWithText("Ogg Opus audio").getBoundsInRoot()
        fake.setNotes(testNote("n1", "Call the plumber"))
        waitForTheSizes()
        rule.onNodeWithText("Call the plumber").assertExists()
        assertSameBounds("include section", include, rule.onNodeWithText("INCLUDE").getBoundsInRoot())
        assertSameBounds("markdown line", markdown, rule.onNodeWithText("One .md file").getBoundsInRoot())
        assertSameBounds("audio line", audio, rule.onNodeWithText("Ogg Opus audio").getBoundsInRoot())
    }

    @Test fun aSegmentedOptionKeepsItsLabelWhenPicked() {
        var picked by mutableStateOf("a")
        rule.setScreen { Segmented(listOf("a", "bb", "ccc"), picked, { it }, { picked = it }) }
        val before = listOf("a", "bb", "ccc").associateWith { rule.onNodeWithText(it).getBoundsInRoot() }
        picked = "bb"
        rule.waitForIdle()
        before.forEach { (label, bounds) -> assertSameBounds("label $label", bounds, rule.onNodeWithText(label).getBoundsInRoot()) }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.first()
    }

    @Test @Config(qualifiers = "nl-w360dp-h640dp") fun theDateBoxesGiveTheirDateRoomOnA360DpPhoneInDutch() {
        rule.setScreen {
            Row(Modifier.padding(horizontal = 16.dp)) {
                DateBox(LocalDate.of(2026, 12, 14), {}, Modifier.weight(1f))
                DateBox(LocalDate.of(2026, 9, 28), {}, Modifier.weight(1f))
            }
        }
        rule.waitForIdle()
        val dates = rule.onAllNodesWithText("2026", substring = true)
        dates.assertCountEquals(2)
        // The test font has no real glyph widths, so the room the text gets is asserted, not its clipping:
        // a date such as "28 sep 2026" in 14 sp needs about 90 dp.
        for (i in 0..1) assertTrue("date $i has room", dates[i].textLayout().layoutInput.constraints.maxWidth >= 120)
    }

    @Test fun theLibraryDoesNotSayThereAreNoNotesBeforeTheyLoad() {
        val gate = CompletableDeferred<Unit>()
        fake.notesGate = gate
        rule.setScreen { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("No notes yet.").assertDoesNotExist()
        gate.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("No notes yet.").assertExists()
    }

    @Test fun theSelectHeaderKeepsTheRoomOfItsTitleWhenAllAreSelected() {
        fake.setNotes(testNote("n1", "First"), testNote("n2", "Second"))
        rule.setScreen { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("First").performTouchInput { longClick() }
        rule.waitForIdle()
        val before = rule.onNodeWithText("1 selected").textLayout().layoutInput.constraints.maxWidth
        rule.onNodeWithContentDescription("Select all").performClick()
        rule.waitForIdle()
        assertEquals("room of the title", before, rule.onNodeWithText("2 selected").textLayout().layoutInput.constraints.maxWidth)
    }

    @Test fun theFilterMenuKeepsItsSizeBetweenItsPages() {
        fake.setNotes(testNote("n1", "First"))
        rule.setScreen { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Filter notes").performClick()
        rule.waitForIdle()
        val main = rule.onNode(isPopup()).getBoundsInRoot()
        rule.menuItem("Mode").performClick()
        rule.waitForIdle()
        val mode = rule.onNode(isPopup()).getBoundsInRoot()
        assertEquals("width", main.right.value - main.left.value, mode.right.value - mode.left.value, 0.1f)
        assertEquals("height", main.bottom.value - main.top.value, mode.bottom.value - mode.top.value, 0.1f)
    }

    @Test fun theRecordTimerHasDigitsOfOneWidthAndStopTakesThePlaceOfBothButtons() {
        grantRecordPermissions()
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
        assertEquals("tnum", rule.onNodeWithText("00:00").textLayout().layoutInput.style.fontFeatureSettings)
        val meeting = rule.onNodeWithTag("record meeting").getBoundsInRoot()
        val note = rule.onNodeWithTag("record note").getBoundsInRoot()
        assertEquals("both buttons on one line", meeting.top.value, note.top.value, 0.1f)
        assertEquals("both buttons as high", meeting.bottom.value - meeting.top.value, note.bottom.value - note.top.value, 0.1f)
        // The two halves may differ by one pixel when the width is odd.
        assertEquals("both buttons as wide", meeting.right.value - meeting.left.value, note.right.value - note.left.value, 1.1f)
        assertTrue("Note is on the right", note.left.value > meeting.right.value)
        assertEquals("the gap between the leaves", 12f, note.left.value - meeting.right.value, 0.6f)
        assertEquals("the side margin", 24f, meeting.left.value, 0.6f)
        pauseBetweenTaps()
        rule.onNodeWithTag("record note").performClick()
        rule.waitForIdle()
        val stop = rule.onNodeWithTag("record stop").getBoundsInRoot()
        assertEquals("Stop stays at the height of the buttons", meeting.top.value, stop.top.value, 0.1f)
        assertEquals("Stop keeps the height of the buttons", meeting.bottom.value - meeting.top.value, stop.bottom.value - stop.top.value, 0.1f)
        assertEquals("Stop starts where Meeting started", meeting.left.value, stop.left.value, 0.1f)
        assertEquals("Stop ends where Note ended", note.right.value, stop.right.value, 0.1f)
        assertEquals("Stop is in the middle", rule.onRoot().getBoundsInRoot().right.value / 2, (stop.left.value + stop.right.value) / 2, 0.6f)
    }

    @Test fun theAudioTimeGrowsWithItsTextAndNeverShrinksBelowItsSlot() {
        var text by mutableStateOf("00:12 / 01:00")
        rule.setScreen { Row { AudioTime(text) } }
        val short = rule.onNodeWithText("00:12 / 01:00").getBoundsInRoot()
        assertEquals("slot", 104f, short.right.value - short.left.value, 0.6f)
        text = "1:00:12 / 10:01:00 ".repeat(8).trim()
        rule.waitForIdle()
        val long = rule.onNodeWithText(text).getBoundsInRoot()
        assertTrue("a long time is not clipped to 112 dp: ${long.right.value - long.left.value}", long.right.value - long.left.value > 104f)
    }

    private val mb = 1_000_000L

    private fun model(id: String, name: String, state: ModelState, active: Boolean = false) =
        ModelInfo(id, name, listOf("en", "nl"), 466 * mb, state, active, "About $name.", "https://example.org/$id.tar.bz2")

    @Test fun aModelCardKeepsItsSizeInEveryState() {
        fake.setModels(model("a", "Alpha", ModelState.Ready(640 * mb), active = true), model("b", "Beta", ModelState.Ready(300 * mb)))
        rule.setScreen { ModelScreen(fake, {}) }
        rule.waitForIdle()
        val card = rule.onNodeWithTag("model card b").getBoundsInRoot()
        val getAnother = rule.onNodeWithText("Get another model").getBoundsInRoot()
        val states = listOf(
            model("b", "Beta", ModelState.Downloading(1 * mb, 466 * mb)),
            model("b", "Beta", ModelState.Downloading(123 * mb, 466 * mb)),
            model("b", "Beta", ModelState.Unpacking(5 * mb, 10 * mb)),
            model("b", "Beta", ModelState.Failed("no network")),
            model("b", "Beta", ModelState.Ready(300 * mb), active = true),
        )
        states.forEach { state ->
            fake.setModels(model("a", "Alpha", ModelState.Ready(640 * mb), active = state.active.not()), state)
            rule.waitForIdle()
            assertSameBounds("card of ${state.state}", card, rule.onNodeWithTag("model card b").getBoundsInRoot())
            assertSameBounds("get another button after ${state.state}", getAnother, rule.onNodeWithText("Get another model").getBoundsInRoot())
        }
    }

    @Test fun theGetAnotherButtonStaysWhenTheHintsComeAndGo() {
        rule.setScreen { ModelScreen(fake, {}) }
        rule.waitForIdle()
        val button = rule.onNodeWithText("Get another model").getBoundsInRoot()
        fake.setModels(model("a", "Alpha", ModelState.Ready(640 * mb), active = true), model("b", "Beta", ModelState.Ready(300 * mb)))
        rule.waitForIdle()
        // The size text is written out, so the test does not use the function that makes it.
        rule.onNodeWithText("Models use 0.94 GB of this phone").assertExists()
        assertSameBounds("button", button, rule.onNodeWithText("Get another model").getBoundsInRoot())
    }

    @Test fun theTrailingControlOfACardHasOneSlotInEveryState() {
        fake.setModels(model("a", "Alpha", ModelState.Missing, active = true))
        rule.setScreen { ModelScreen(fake, {}) }
        rule.waitForIdle()
        val get = rule.onNodeWithContentDescription("Get").getBoundsInRoot()
        fake.setModels(model("a", "Alpha", ModelState.Downloading(1 * mb, 466 * mb), active = true))
        rule.waitForIdle()
        assertSameBounds("cancel", get, rule.onNodeWithContentDescription("Cancel").getBoundsInRoot())
        fake.setModels(model("a", "Alpha", ModelState.Failed("x"), active = true))
        rule.waitForIdle()
        assertSameBounds("try again", get, rule.onNodeWithContentDescription("Try again").getBoundsInRoot())
    }

    @Test fun aFinishedModelStaysOnTheAddPageSoTheLinkSectionStays() {
        fake.setModels(model("b", "Beta", ModelState.Downloading(400 * mb, 466 * mb), active = true))
        rule.setScreen { ModelAddScreen(fake) {} }
        rule.waitForIdle()
        val own = rule.onNodeWithText("YOUR OWN LINK OR FILE").getBoundsInRoot()
        fake.setModels(model("b", "Beta", ModelState.Ready(466 * mb), active = true))
        rule.waitForIdle()
        rule.onNodeWithText("Beta").assertExists()
        assertSameBounds("link section", own, rule.onNodeWithText("YOUR OWN LINK OR FILE").getBoundsInRoot())
    }
}
