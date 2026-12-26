package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.ModelState
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
class RecordScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var libraries = 0
    private var settings = 0

    @Before fun setUp() {
        grantRecordPermissions()
    }

    private fun show() {
        rule.setScreen { RecordScreen(fake, onLibrary = { libraries++ }, onSettings = { settings++ }) }
        rule.waitForIdle()
    }

    /** The big part of the record button, whatever its state says. */
    private fun record() {
        pauseBetweenTaps()
        rule.onNode(hasText("Note") or hasText("Stop")).performClick()
    }

    @Test fun idleScreenShowsTheButtonsAndTheMissingModelHint() {
        show()
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        rule.onNodeWithText("00:00").assertIsDisplayed()
        rule.onNodeWithText("The transcription model is not on this phone yet. Notes are recorded and wait. Open Settings to download it.").assertIsDisplayed()
    }

    @Test fun theModelHintGoesWhenTheModelIsReady() {
        fake.setModel(ModelState.Ready(1))
        show()
        rule.onAllNodesWithText("The transcription model is not on this phone yet.", substring = true).assertCountEquals(0)
    }

    @Test fun libraryAndSettingsButtonsCallBack() {
        show()
        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, libraries)
        assertEquals(1, settings)
    }

    @Test fun tappingRecordStartsAndTappingStopOpensTheTagStep() {
        show()
        record()
        rule.waitForIdle()
        assertEquals(1, fake.recordingsStarted)
        rule.onNodeWithText("Stop").assertIsDisplayed()
        record()
        rule.waitForIdle()
        assertEquals(listOf(true), fake.stopCalls)
        rule.onNodeWithText("Add tags").assertIsDisplayed()
    }

    @Test fun theLiveWordsAndTheTimerShowWhileRecording() {
        show()
        record()
        fake.setLive("Remind me to call the plumber")
        rule.waitForIdle()
        rule.onNodeWithText("Remind me to call the plumber").assertIsDisplayed()
        rule.passTime(3_100)
        rule.settle()
        rule.onNodeWithText("00:03").assertIsDisplayed()
    }

    @Test fun wordsThatMayStillChangeShowAtTheEndOfTheText() {
        show()
        record()
        fake.setLive("Buy milk and bread", tentative = "and bread")
        rule.waitForIdle()
        rule.onNodeWithText("Buy milk and bread").assertIsDisplayed()
        val styled = withTentative("Buy milk and bread", "and bread", SpanStyle(fontStyle = FontStyle.Italic))
        assertEquals(1, styled.spanStyles.size)
        assertEquals("Buy milk ", styled.text.substring(0, styled.spanStyles.single().start))
        assertEquals("and bread", styled.text.substring(styled.spanStyles.single().start))
        // A tentative text that is not the end of the paragraph is left plain.
        assertTrue(withTentative("Buy milk", "and bread", SpanStyle(fontStyle = FontStyle.Italic)).spanStyles.isEmpty())
    }

    @Test fun liveWordsInParagraphsAreSplitOnLineBreaks() {
        show()
        record()
        fake.setLive("First line\n\nSecond line\nThird line")
        rule.waitForIdle()
        rule.onNodeWithText("First line").assertIsDisplayed()
        rule.onNodeWithText("Second line").assertIsDisplayed()
        rule.onNodeWithText("Third line").assertIsDisplayed()
    }

    @Test fun veryLongLiveTextDoesNotBreakTheScreen() {
        show()
        record()
        fake.setLive("word ".repeat(20_000))
        rule.waitForIdle()
        rule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test fun aStartThatIsRefusedShowsAToastAndStaysIdle() {
        fake.nextStartResult = StartResult.STORAGE_FULL
        show()
        record()
        rule.waitForIdle()
        assertEquals("The phone storage is almost full. Delete or export notes, or free space, to record.", ShadowToast.getTextOfLatestToast())
        rule.onNodeWithText("Note").assertIsDisplayed()
        assertEquals(RecordingState.Idle, fake.recordingState.value)
    }

    @Test fun aNotAllowedStartSaysSo() {
        fake.nextStartResult = StartResult.NOT_ALLOWED
        show()
        record()
        rule.waitForIdle()
        assertEquals("Recording could not start", ShadowToast.getTextOfLatestToast())
    }

    @Test fun withoutThePermissionsNoNoteStartsUntilTheyAreGiven() {
        org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        show()
        record()
        rule.waitForIdle()
        assertTrue(fake.startCalls.isEmpty())
    }

    @Test fun theMeetingEntryOfTheMenuIsDisabled() {
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.waitForIdle()
        rule.menuItem("Meeting").assertIsDisplayed()
        rule.menuItem("Meeting").assertIsNotEnabled()
    }

    // The stress sequences.

    @Test fun recordTappedTwiceFastStartsOneNote() = tapFast(2)

    @Test fun recordTappedThreeTimesFastStartsOneNoteAndStopsNothing() = tapFast(3)

    @Test fun recordTappedTenTimesFastStartsOneNote() = tapFast(10)

    /** Every tap sees the screen as it was before the first one, as when the finger is faster than a frame. */
    private fun tapFast(times: Int) {
        show()
        val button = rule.onNodeWithText("Note")
        rule.tapAtOnce(*Array(times) { button })
        assertEquals("one note is recorded", 1, fake.recordingsStarted)
        assertEquals("the other taps of the burst do nothing", listOf(StartResult.STARTED), fake.startResults)
        assertTrue("the taps never stop the note", fake.stopCalls.isEmpty())
        rule.onNodeWithText("Stop").assertIsDisplayed()
        assertEquals(null, fake.tagPrompt.value)
        record()
        rule.waitForIdle()
        assertEquals("a tap after the burst stops the note", listOf(true), fake.stopCalls)
    }

    @Test fun recordTappedTenTimesWithAFrameBetweenEachEndsInAConsistentState() {
        show()
        repeat(10) {
            record()
            rule.waitForIdle()
        }
        // Start, stop, start, stop and so on: ten taps leave the recorder idle with the tag step of the last note open.
        assertEquals(5, fake.recordingsStarted)
        assertEquals(List(5) { true }, fake.stopCalls)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        rule.onNodeWithText("Add tags").assertIsDisplayed()
    }

    @Test fun startThenStopAtOnceOpensTheTagStepOfThatNote() {
        show()
        record()
        rule.waitForIdle()
        record()
        rule.waitForIdle()
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        assertEquals("note-1", fake.tagPrompt.value)
    }

    @Test fun startThenStopAtOnceWithoutSoundShowsNoTagStep() {
        fake.heardSound = false
        show()
        record()
        rule.waitForIdle()
        record()
        rule.waitForIdle()
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onAllNodesWithText("Add tags").assertCountEquals(0)
    }

    @Test fun startAndStopInOneFrameStartsOnceAndStopsOnce() {
        show()
        val start = rule.onNodeWithText("Note")
        // The second tap comes before the screen shows the recording, and does nothing.
        rule.tapAtOnce(start, start)
        assertEquals(listOf(StartResult.STARTED), fake.startResults)
        assertTrue(fake.recordingState.value is RecordingState.Recording)
        pauseBetweenTaps()
        val stop = rule.onNodeWithText("Stop")
        rule.tapAtOnce(stop, stop)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        assertEquals(listOf(true), fake.stopCalls)
        assertEquals("note-1", fake.tagPrompt.value)
        rule.onNodeWithText("Add tags").assertIsDisplayed()
    }

    @Test fun theNoteStartedElsewhereShowsAtOnce() {
        show()
        fake.start(nl.elegast.core.NoteMode.NOTE)
        rule.waitForIdle()
        rule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test fun theBigButtonStartsANoteThatGetsTheTagStep() {
        show()
        record()
        assertEquals(listOf(nl.elegast.core.NoteMode.NOTE), fake.startCalls)
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals("note-1", fake.tagPrompt.value)
    }

    @Test fun theMenuEntryStartsAQuickNoteWithoutATagStep() {
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.onNodeWithText("Quick note").performClick()
        rule.waitForIdle()
        assertEquals(listOf(nl.elegast.core.NoteMode.QUICK), fake.startCalls)
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals(listOf(true), fake.stopCalls)
        assertEquals(null, fake.tagPrompt.value)
        rule.onNodeWithText("Note").assertIsDisplayed()
    }
}
