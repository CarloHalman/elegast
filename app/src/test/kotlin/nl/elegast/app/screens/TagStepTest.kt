package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.FailureReason
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import nl.elegast.core.TagClipResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagStepTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeElegast()

    @Before fun setUp() {
        grantRecordPermissions()
        setDefaultRecordAction(nl.elegast.core.NoteMode.NOTE)
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = ""))
        fake.setTags(testTag("a", "home", noteCount = 2), testTag("b", "work", noteCount = 1))
    }

    /** The record screen with a note that waits for its tags. */
    private fun showStep(noteId: String = "note-1") {
        fake.setPrompt(noteId)
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
    }

    private fun field() = rule.onNode(hasSetTextAction())

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test fun theStepShowsItsPartsAndTheTags() {
        showStep()
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        rule.onNodeWithText("Closes in 5 s").assertIsDisplayed()
        rule.onNodeWithText("Type or speak tags").assertIsDisplayed()
        rule.onNodeWithText("home").assertIsDisplayed()
        rule.onAllNodesWithText("2 notes").assertCountEquals(0)
        rule.onNodeWithText("work").assertIsDisplayed()
        rule.onNodeWithText("OK").assertIsDisplayed()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun withoutTagsTheStepSaysWordsBecomeTags() {
        fake.setTags()
        showStep()
        rule.onNodeWithText("No tags yet. A word you type here becomes a tag.").assertIsDisplayed()
    }

    @Test fun typedWordsAndPickedTagsAreSavedOnOk() {
        showStep()
        field().performTextInput("plumber, urgent")
        rule.onNodeWithText("work").performClick()
        rule.onNodeWithText("home").performClick()
        rule.onNodeWithText("home").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "plumber, urgent", listOf("b"))), fake.finishTaggingCalls)
        assertEquals(null, fake.tagPrompt.value)
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onAllNodesWithText("Add tags").assertCountEquals(0)
    }

    @Test fun okTappedTwiceFastSavesOnce() {
        showStep()
        field().performTextInput("once")
        val ok = rule.onNodeWithText("OK")
        rule.tapAtOnce(ok, ok, ok)
        assertEquals(1, fake.finishTaggingCalls.size)
    }

    @Test fun okOnAnEmptyStepClosesItWithoutTags() {
        showStep()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "", emptyList<String>())), fake.finishTaggingCalls)
        assertEquals(null, fake.tagPrompt.value)
    }

    @Test fun theCountdownRunsDown() {
        showStep()
        rule.passTime(2_100)
        rule.settle()
        rule.onNodeWithText("Closes in 3 s").assertIsDisplayed()
    }

    @Test fun aTypedStepStopsCountingAndWaitsForOk() {
        showStep()
        field().performTextInput("idea")
        rule.passTime(20_000)
        rule.settle()
        rule.waitForIdle()
        assertTrue(fake.finishTaggingCalls.isEmpty())
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        rule.onAllNodesWithText("Closes in", substring = true).assertCountEquals(0)
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "idea", emptyList<String>())), fake.finishTaggingCalls)
        assertEquals(null, fake.tagPrompt.value)
    }

    @Test fun anEmptyStepClosesByItselfToo() {
        showStep()
        rule.passTime(5_600)
        rule.settle()
        rule.waitForIdle()
        assertEquals(1, fake.finishTaggingCalls.size)
        assertEquals(null, fake.tagPrompt.value)
    }

    @Test fun typingKeepsTheStepOpenUntilOk() {
        showStep()
        for (i in 1..6) {
            rule.passTime(2_000)
            rule.settle()
            field().performTextReplacement("word$i")
        }
        rule.passTime(20_000)
        rule.settle()
        assertTrue("typing stopped the countdown for good", fake.finishTaggingCalls.isEmpty())
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "word6", emptyList<String>())), fake.finishTaggingCalls)
    }

    @Test fun tickingATagStopsTheCountdownForGood() {
        showStep()
        rule.passTime(4_000)
        rule.settle()
        rule.onNodeWithText("work").performClick()
        rule.passTime(20_000)
        rule.settle()
        assertTrue(fake.finishTaggingCalls.isEmpty())
        rule.onAllNodesWithText("Closes in", substring = true).assertCountEquals(0)
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "", listOf("b"))), fake.finishTaggingCalls)
    }

    @Test fun okAndTheTimerInTheSameMomentSaveOnce() {
        showStep()
        field().performTextInput("same")
        rule.passTime(4_900)
        rule.tapAtOnce(rule.onNodeWithText("OK"))
        rule.passTime(1_000)
        rule.waitForIdle()
        assertEquals(1, fake.finishTaggingCalls.size)
        assertEquals("same", fake.finishTaggingCalls.single().second)
    }

    @Test fun recordAndOkTappedTogetherSaveOnceAndStartOneNote() {
        showStep()
        field().performTextInput("together")
        rule.tapAtOnce(rule.onNodeWithText("OK"), rule.onNodeWithText("Note"))
        assertEquals(listOf(Triple("note-1", "together", emptyList<String>())), fake.finishTaggingCalls)
        assertEquals(1, fake.recordingsStarted)
        assertTrue(fake.recordingState.value is RecordingState.Recording)
        rule.onNodeWithText("Stop").assertIsDisplayed()
        rule.onAllNodesWithText("Add tags").assertCountEquals(0)
    }

    @Test fun recordThenOkTappedTogetherSaveOnceAndStartOneNote() {
        showStep()
        field().performTextInput("together")
        rule.tapAtOnce(rule.onNodeWithText("Note"), rule.onNodeWithText("OK"))
        assertEquals(listOf(Triple("note-1", "together", emptyList<String>())), fake.finishTaggingCalls)
        assertEquals(1, fake.recordingsStarted)
        rule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test fun recordOnAnEmptyStepStartsTheNextNoteWithoutSavingTags() {
        showStep()
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        assertTrue(fake.finishTaggingCalls.isEmpty())
        assertEquals(1, fake.recordingsStarted)
        rule.onNodeWithText("Stop").assertIsDisplayed()
        assertEquals(null, fake.tagPrompt.value)
    }

    @Test fun recordTappedTwiceFastInTheStepStartsOneNote() {
        showStep()
        val record = rule.onNodeWithText("Note")
        rule.tapAtOnce(record, record)
        assertEquals(1, fake.recordingsStarted)
        assertEquals(listOf(StartResult.STARTED), fake.startResults)
        rule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test fun backSavesWhatWasEntered() {
        showStep()
        field().performTextInput("by back")
        back()
        assertEquals(listOf(Triple("note-1", "by back", emptyList<String>())), fake.finishTaggingCalls)
        rule.onAllNodesWithText("Add tags").assertCountEquals(0)
    }

    @Test fun backOnAnEmptyStepClosesItAndSavesNothingTwice() {
        showStep()
        back()
        assertEquals(1, fake.finishTaggingCalls.size)
        assertEquals(null, fake.tagPrompt.value)
    }

    @Test fun aStepRemovedFromOutsideSavesWhatWasTypedOnce() {
        showStep()
        field().performTextInput("late")
        fake.start(nl.elegast.core.NoteMode.NOTE)
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "late", emptyList<String>())), fake.finishTaggingCalls)
        assertEquals("no dictation ran, so none is cancelled", 0, fake.tagClipCancels)
    }

    @Test fun aStepRemovedFromOutsideCancelsADictationThatRecords() {
        showStep()
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.waitForIdle()
        fake.start(nl.elegast.core.NoteMode.NOTE)
        rule.waitForIdle()
        assertEquals(1, fake.tagClipCancels)
        rule.onAllNodesWithText("Add tags").assertCountEquals(0)
    }

    @Test fun aNewNoteStartsWithAnEmptyStep() {
        showStep()
        field().performTextInput("first")
        fake.stop(withTagStep = false)
        fake.start(nl.elegast.core.NoteMode.NOTE)
        rule.waitForIdle()
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        field().assertFieldText("")
    }

    @Test fun dictationAddsWordsAndKeepsTheStepOpen() {
        fake.clipResult = TagClipResult(listOf("call", "plumber"))
        showStep()
        field().performTextInput("urgent")
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.tagClipStarts)
        rule.onNodeWithContentDescription("Stop dictating tags").assertIsDisplayed()
        rule.onNodeWithText("OK").assertIsNotEnabled()
        rule.passTime(9_000)
        rule.settle()
        assertTrue("speaking keeps the step open", fake.finishTaggingCalls.isEmpty())
        rule.onNodeWithContentDescription("Stop dictating tags").performClick()
        rule.waitForIdle()
        field().assertFieldText("urgent call plumber")
    }

    @Test fun aDictationEndsWhenTheScreenGoesToTheBackgroundAndItsWordsAreKept() {
        fake.clipResult = TagClipResult(listOf("call", "plumber"))
        showStep()
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.waitForIdle()
        assertEquals(0, fake.tagClipFinishes)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        assertEquals("the clip is finished, the microphone is closed", 1, fake.tagClipFinishes)
        assertEquals("the words are kept, not dropped", 0, fake.tagClipCancels)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        field().assertFieldText("call plumber")
        rule.onNodeWithContentDescription("Dictate tags").assertIsDisplayed()
    }

    @Test fun aDictationThatFailsShowsItsError() {
        fake.clipResult = TagClipResult(emptyList(), "The transcription model is not on this phone yet", FailureReason.MODEL_MISSING)
        showStep()
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.onNodeWithContentDescription("Stop dictating tags").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The speech model is not on this phone yet").assertIsDisplayed()
    }

    @Test fun aMicrophoneThatCannotStartShowsAMessage() {
        fake.clipStartResult = StartResult.NOT_ALLOWED
        showStep()
        rule.onNodeWithContentDescription("Dictate tags").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The microphone could not start").assertIsDisplayed()
        rule.onNodeWithContentDescription("Dictate tags").assertIsDisplayed()
    }

    @Test fun veryLongTagTextIsSavedWhole() {
        showStep()
        val long = (1..800).joinToString(" ") { "tag$it" }
        field().performTextInput(long)
        rule.waitForIdle()
        field().assertFieldText(long)
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(long, fake.finishTaggingCalls.single().second)
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun oneVeryLongWordWithoutSpacesIsSavedWhole() {
        showStep()
        val long = "x".repeat(20_000)
        field().performTextInput(long)
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(long, fake.finishTaggingCalls.single().second)
    }

    @Test fun quotesSymbolsAndEmojiAreSavedAsTyped() {
        showStep()
        val text = "\"quoted\" it's 50% \uD83D\uDE00 <b> a/b\\c \u202Eabc"
        field().performTextInput(text)
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(text, fake.finishTaggingCalls.single().second)
    }

    private val failure = nl.elegast.core.TagSaveFailure("note-1", "work, home", listOf("a"), "database or disk is full", FailureReason.NO_SPACE)

    @Test fun aTagSaveThatFailedShowsItsReasonAndCanBeRetriedOrDismissed() {
        fake.setTagSaveFailure(failure)
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("Tags not saved").assertIsDisplayed()
        rule.onNodeWithText("What you entered: work, home").assertIsDisplayed()
        rule.onNodeWithText("Reason: Not enough free storage").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.retryTagSaveCalls)
        rule.onNodeWithText("Tags not saved").assertIsDisplayed()
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.dismissTagSaveFailureCalls)
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }

    @Test fun failedSavesOfSeveralNotesShowTheFirstAndHowManyMoreWait() {
        fake.setTagSaveFailures(listOf(failure, nl.elegast.core.TagSaveFailure("note-2", "garden", emptyList(), "database or disk is full")))
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
        rule.onNodeWithText("What you entered: work, home").assertIsDisplayed()
        rule.onNodeWithText("One more note waits with tags that were not saved. Retry saves them all.").assertIsDisplayed()
        // Dismiss gives up on the entry shown only; the next one comes up.
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(listOf("note-2"), fake.tagSaveFailures.value.map { it.noteId })
        rule.onNodeWithText("What you entered: garden").assertIsDisplayed()
        rule.onAllNodesWithText("One more note waits with tags that were not saved. Retry saves them all.").assertCountEquals(0)
    }

    @Test fun withoutAFailureTheRecordScreenShowsNoFailureCard() {
        rule.setScreen { RecordScreen(fake, onLibrary = {}, onSettings = {}) }
        rule.waitForIdle()
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }
}
