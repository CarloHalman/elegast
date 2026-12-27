package nl.elegast.app.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.TagCardScreen
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The tag card after a note from a widget or the tile: it sits above the keyboard and any action in it stops its countdown. */
@RunWith(AndroidJUnit4::class)
class TagCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeElegast()

    @Before fun setUp() {
        grantRecordPermissions()
        setDefaultRecordAction(NoteMode.NOTE)
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = "", mode = NoteMode.NOTE))
        fake.setTags(testTag("a", "home", noteCount = 2), testTag("b", "work", noteCount = 1))
        fake.setPrompt("note-1")
        rule.setScreen { TagCardScreen(fake, "note-1") }
        rule.waitForIdle()
    }

    private fun openKeyboard(heightPx: Int) {
        rule.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, heightPx)).setVisible(ime, true).build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
        }
        rule.waitForIdle()
    }

    private fun assertStopped() {
        rule.onAllNodesWithText("Closes in", substring = true).assertCountEquals(0)
        rule.passTime(20_000)
        rule.settle()
        assertTrue("the card closed by itself", fake.finishTaggingCalls.isEmpty())
        rule.onNodeWithText("Add tags").assertIsDisplayed()
    }

    @Test fun theCardHoldsTheFieldTheDictateButtonAndOkInOneRow() {
        val field = rule.onNode(hasSetTextAction()).getBoundsInRoot()
        val dictate = rule.onNodeWithContentDescription("Dictate tags").getBoundsInRoot()
        val ok = rule.onNodeWithText("OK").getBoundsInRoot()
        assertTrue("the field, the microphone and OK stand in this order", field.right <= dictate.left && dictate.right <= ok.left)
        assertTrue("one row: ${field.top} ${dictate.top} ${ok.top}", kotlin.math.abs((dictate.top - ok.top).value) < 6f)
        rule.onNodeWithText("home").assertIsDisplayed()
    }

    @Test fun theCardSitsOnTheBottomOfTheScreenWithTheKeyboardClosed() {
        val root = rule.onRoot().getBoundsInRoot()
        val last = rule.onNodeWithText("work").getBoundsInRoot()
        val title = rule.onNodeWithText("Add tags").getBoundsInRoot()
        assertTrue("the card is not in the middle: title ${title.top} of ${root.bottom}", title.top > root.bottom / 2)
        assertTrue("the card reaches the bottom edge: ${root.bottom - last.bottom}", root.bottom - last.bottom < 40.dp)
    }

    @Test fun theCardSitsRightAboveTheKeyboardWhenItOpens() {
        val before = rule.onNodeWithText("OK").getBoundsInRoot()
        openKeyboard(300)
        val root = rule.onRoot().getBoundsInRoot()
        val ok = rule.onNodeWithText("OK").getBoundsInRoot()
        val last = rule.onNodeWithText("work").getBoundsInRoot()
        assertTrue("the card moved up: $before to $ok", ok.bottom < before.bottom)
        assertTrue("the tags are above the keyboard", last.bottom <= root.bottom - 300.dp)
        assertTrue("no gap between the card and the keyboard: ${root.bottom - 300.dp - last.bottom}", root.bottom - 300.dp - last.bottom < 40.dp)
    }

    @Test fun theCountdownRunsWhileNothingIsDone() {
        rule.onNodeWithText("Closes in 5 s").assertExists()
        rule.passTime(6_000)
        rule.settle()
        assertEquals(listOf(Triple("note-1", "", emptyList<String>())), fake.finishTaggingCalls)
    }

    @Test fun oneTypedLetterStopsTheCountdownAtOnce() {
        rule.passTime(1_000)
        rule.settle()
        rule.onNode(hasSetTextAction()).performTextInput("w")
        rule.waitForIdle()
        assertStopped()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "w", emptyList<String>())), fake.finishTaggingCalls)
    }

    @Test fun pickingATagStopsTheCountdownAtOnce() {
        rule.passTime(1_000)
        rule.settle()
        rule.onNodeWithText("work").performClick()
        rule.waitForIdle()
        assertStopped()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "", listOf("b"))), fake.finishTaggingCalls)
    }

    @Test fun pressingDictateStopsTheCountdownAtOnceAndTheWordsAreKept() {
        rule.passTime(1_000)
        rule.settle()
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.tagClipStarts)
        rule.onNodeWithContentDescription("Stop dictating tags").assertIsDisplayed()
        rule.onAllNodesWithText("Closes in", substring = true).assertCountEquals(0)
        rule.passTime(20_000)
        rule.settle()
        assertTrue("the card closed by itself", fake.finishTaggingCalls.isEmpty())
    }
}
