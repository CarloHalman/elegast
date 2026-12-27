package nl.elegast.app.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertTrue
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.RecordScreen
import nl.elegast.app.TagCardScreen
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import kotlinx.coroutines.CompletableDeferred
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The tag step and the tag card in two states each: nothing under the finger may move between them. */
@RunWith(AndroidJUnit4::class)
class TagLayoutShiftTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeElegast()

    @Before fun setUp() {
        grantRecordPermissions()
        setDefaultRecordAction(NoteMode.NOTE)
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = "", mode = NoteMode.NOTE))
        fake.setTags(testTag("a", "home", noteCount = 2), testTag("b", "work", noteCount = 1))
    }

    private fun showStep() {
        fake.setPrompt("note-1")
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
    }

    private fun showCard() {
        fake.setPrompt("note-1")
        rule.setScreen { TagCardScreen(fake, "note-1") }
        rule.waitForIdle()
    }

    @Test fun theTagsStayPutWhenTheFirstTouchRemovesTheCountdown() {
        showStep()
        rule.onNodeWithText("Closes in 5 s").assertExists()
        val work = rule.onNodeWithText("work").getBoundsInRoot()
        rule.onNodeWithText("home").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Closes in 5 s").assertDoesNotExist()
        assertSameBounds("tag chip", work, rule.onNodeWithText("work").getBoundsInRoot())
    }

    @Test fun theCardKeepsItsSizeWhenTheFirstTouchRemovesTheCountdown() {
        showCard()
        rule.onNodeWithText("Closes in 5 s").assertExists()
        val ok = rule.onNodeWithText("OK").getBoundsInRoot()
        val work = rule.onNodeWithText("work").getBoundsInRoot()
        rule.onNodeWithText("home").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Closes in 5 s").assertDoesNotExist()
        assertSameBounds("OK button", ok, rule.onNodeWithText("OK").getBoundsInRoot())
        assertSameBounds("tag chip", work, rule.onNodeWithText("work").getBoundsInRoot())
    }

    @Test fun theCardOpensAtItsFinalSizeAndDoesNotClaimThereAreNoTags() {
        val gate = CompletableDeferred<Unit>()
        fake.tagsGate = gate
        showCard()
        rule.onNodeWithText("No tags yet. A word you type here becomes a tag.").assertDoesNotExist()
        val ok = rule.onNodeWithText("OK").getBoundsInRoot()
        val title = rule.onNodeWithText("Add tags").getBoundsInRoot()
        gate.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("home").assertExists()
        assertSameBounds("OK button", ok, rule.onNodeWithText("OK").getBoundsInRoot())
        assertSameBounds("title", title, rule.onNodeWithText("Add tags").getBoundsInRoot())
    }

    @Test fun theStepDoesNotClaimThereAreNoTagsBeforeTheyLoad() {
        fake.tagsGate = CompletableDeferred()
        showStep()
        rule.onNodeWithText("No tags yet. A word you type here becomes a tag.").assertDoesNotExist()
    }

    /** Opens the keyboard as the system does: an ime inset of [heightPx] pixels, which is as many dp on the test screen. */
    private fun openKeyboard(heightPx: Int) {
        rule.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, heightPx)).setVisible(ime, true).build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
        }
        rule.waitForIdle()
    }

    @Test fun theRecordButtonOfTheStepSitsOnTheKeyboardWhenItIsOpen() {
        showStep()
        val before = rule.onNodeWithText("Note").getBoundsInRoot()
        openKeyboard(150)
        val root = rule.onRoot().getBoundsInRoot()
        val button = rule.onNodeWithText("Note").getBoundsInRoot()
        assertTrue("the button moved up for the keyboard: $before to $button", button.bottom < before.bottom)
        assertTrue("no shelf gap under the button: ${root.bottom - 150.dp - button.bottom}", root.bottom - 150.dp - button.bottom <= 20.dp)
    }

    @Test fun theOkButtonOfTheCardStaysReachableWithTheKeyboardOpen() {
        fake.setTags(*(1..30).map { testTag("t$it", "tag number $it") }.toTypedArray())
        showCard()
        openKeyboard(300)
        rule.onNodeWithText("OK").performScrollTo().assertIsDisplayed()
    }
}
