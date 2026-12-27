package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.LiveText
import nl.elegast.core.ModelState
import nl.elegast.core.Note
import nl.elegast.core.Segment
import nl.elegast.core.TextLine
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
class RecordScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var libraries = 0
    private var settings = 0
    private val opened = mutableListOf<String>()

    @Before fun setUp() {
        grantRecordPermissions()
    }

    private var models = 0

    private fun show() {
        rule.setScreen { RecordScreen(fake, onLibrary = { libraries++ }, onSettings = { settings++ }, onOpenNote = { opened += it }, onModels = { models++ }) }
        rule.waitForIdle()
    }

    /** The Note button while idle, the Stop button while recording. */
    private fun record() {
        pauseBetweenTaps()
        rule.onNode(hasTestTag("record note") or hasTestTag("record stop")).performClick()
    }

    @Test fun idleScreenShowsTheButtonsAndTheMissingModelHint() {
        show()
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Meeting").assertIsDisplayed()
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        rule.onNodeWithText("00:00").assertIsDisplayed()
        rule.onNodeWithText("The transcription model is not on this phone yet. Notes are recorded and wait. Open Settings to download it.").assertIsDisplayed()
    }

    @Test fun aFailedModelDownloadIsSaidAndTheHintOpensTheModels() {
        fake.setModel(ModelState.Failed("Unable to resolve host", nl.elegast.core.FailureReason.NO_NETWORK))
        show()
        val hint = "The transcription model could not be downloaded: No internet connection. Notes are recorded and wait. Tap here to try again."
        rule.onNodeWithText(hint).assertIsDisplayed()
        rule.onNodeWithText(hint).performClick()
        assertEquals(1, models)
        assertEquals(0, settings)
    }

    @Test fun noNoteMeansNoLinkToIt() {
        show()
        rule.onAllNodesWithText("Last note", substring = true).assertCountEquals(0)
    }

    @Test fun theLastNoteMadeIsOneTapAway() {
        fake.setNotes(
            testNote("old", "Budget review", createdAtMillis = 1_000L),
            testNote("new", "Call the plumber", createdAtMillis = 5_000L),
        )
        show()
        rule.onNodeWithText("Last note: Call the plumber").performClick()
        assertEquals(listOf("new"), opened)
    }

    @Test fun theLinkStaysWhenTheTranscriptHasFaded() {
        fake.setNotes(testNote("new", "Call the plumber", createdAtMillis = 5_000L))
        show()
        fake.setLive("Remind me")
        rule.waitForIdle()
        rule.passTime(LineAge.SHOWN_MS + 500)
        rule.settle()
        rule.onAllNodesWithText("Remind me").assertCountEquals(0)
        rule.onNodeWithText("Last note: Call the plumber").assertIsDisplayed()
    }

    @Test fun aNoteOpenedAfterTheNewestIsTheLastNote() {
        fake.setNotes(
            testNote("old", "Budget review", createdAtMillis = 1_000L),
            testNote("new", "Call the plumber", createdAtMillis = 5_000L),
        )
        RecordPrefs(ApplicationProvider.getApplicationContext<Application>()).opened("old")
        show()
        rule.onNodeWithText("Last note: Budget review").assertIsDisplayed()
    }

    @Test fun aNoteWithoutATitleIsCalledUntitled() {
        fake.setNotes(testNote("new", "", NoteStatus.PENDING, createdAtMillis = 5_000L))
        show()
        rule.onNodeWithText("Last note: Untitled").assertIsDisplayed()
    }

    @Test fun aReadNoteWithoutWordsSaysThereWasNoSpeech() {
        fake.setNotes(testNote("new", "", text = "", createdAtMillis = 5_000L))
        show()
        rule.onNodeWithText("Last note: (no speech)").assertIsDisplayed()
    }

    @Test fun theLinkDoesNotMoveTheRestOfTheScreen() {
        show()
        val before = rule.onNodeWithText("Library").getBoundsInRoot()
        val wave = rule.onNodeWithTag("waveform").getBoundsInRoot()
        fake.setNotes(testNote("new", "Call the plumber", createdAtMillis = 5_000L))
        rule.waitForIdle()
        rule.onNodeWithText("Last note: Call the plumber").assertIsDisplayed()
        assertEquals(before, rule.onNodeWithText("Library").getBoundsInRoot())
        assertEquals(wave, rule.onNodeWithTag("waveform").getBoundsInRoot())
    }

    @Test fun theLibraryIsAShelfAlongTheBottomEdgeUnderTheRecordButton() {
        show()
        val root = rule.onRoot().getBoundsInRoot()
        val shelf = rule.onNodeWithTag("library-shelf").getBoundsInRoot()
        near(root.width, shelf.width)
        near(0.dp, shelf.left)
        near(root.bottom, shelf.bottom)
        near(56.dp, shelf.height)
        val button = rule.onNodeWithText("Note").getBoundsInRoot()
        assertTrue("the record button is above the shelf", button.bottom <= shelf.top - 16.dp + 1.dp)
    }

    @Test fun theShelfOpensTheLibraryFromAnywhereOnTheBar() {
        show()
        rule.onNodeWithTag("library-shelf").performClick()
        assertEquals(1, libraries)
    }

    @Test fun theLibraryButtonSitsBelowTheRecordButton() {
        show()
        val record = rule.onNodeWithText("Note").getBoundsInRoot()
        val library = rule.onNodeWithText("Library").getBoundsInRoot()
        assertTrue("library is below record", library.top >= record.bottom)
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

    @Test fun tappingNoteStartsAndTappingStopJustSaves() {
        show()
        record()
        rule.waitForIdle()
        assertEquals(1, fake.recordingsStarted)
        rule.onNodeWithText("Stop").assertIsDisplayed()
        record()
        rule.waitForIdle()
        assertEquals(1, fake.stopCalls)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Meeting").assertIsDisplayed()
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

    @Test fun everyLineFadesByItsOwnAge() {
        show()
        record()
        val start = AppClock.now()
        fake.setLiveText(LiveText("note-1", NoteMode.NOTE, start, listOf(TextLine(0, "Old line"), TextLine(60_000, "New line"))))
        rule.settle()
        rule.onNodeWithText("Old line").assertIsDisplayed()
        rule.onNodeWithText("New line").assertIsDisplayed()
        // Each line counts from its own time stamp: the old one is past its time and gone, the new one is 65 s old.
        rule.passTime(LineAge.SHOWN_MS + 5_000)
        rule.settle()
        rule.onAllNodesWithText("Old line").assertCountEquals(0)
        rule.onNodeWithText("New line").assertIsDisplayed()
        rule.passTime(60_000)
        rule.settle()
        rule.onAllNodesWithText("New line").assertCountEquals(0)
    }

    @Test fun linesAgedOnAnotherScreenAreGoneWhenTheScreenOpens() {
        // The screen's clock starts at TEST_CLOCK_START when it is shown, whatever clock an earlier test left behind.
        val start = TEST_CLOCK_START - LineAge.SHOWN_MS
        fake.setLiveText(LiveText("note-1", NoteMode.NOTE, start, listOf(TextLine(0, "Said long ago"), TextLine(30_000, "Said a while ago"))))
        show()
        rule.onAllNodesWithText("Said long ago").assertCountEquals(0)
        rule.onNodeWithText("Said a while ago").assertIsDisplayed()
    }

    @Test fun eachLineShowsItsOwnTime() {
        show()
        record()
        fake.setLiveText(LiveText("note-1", NoteMode.NOTE, AppClock.now(), listOf(TextLine(0, "First thing."), TextLine(65_000, "Second thing."))))
        rule.settle()
        rule.onNodeWithText("0:00").assertIsDisplayed()
        rule.onNodeWithText("1:05").assertIsDisplayed()
    }

    @Test fun aReadMeetingShowsWhoSpeaksAboveEachRunOfLines() {
        val start = AppClock.now()
        val meeting = Note(
            testNote("m1", "Standup", mode = NoteMode.MEETING, createdAtMillis = start).summary,
            listOf(
                Segment(0, 0, 5_000, "Speaker 1", "Shall we start? Yes.", listOf(TextLine(0, "Shall we start?"), TextLine(2_000, "Yes."))),
                Segment(1, 6_000, 9_000, "Speaker 2", "Fine by me"),
                Segment(2, 10_000, 12_000, "Speaker 1", "Good"),
            ),
        )
        fake.setNotes(meeting)
        fake.setLiveText(LiveText("m1", NoteMode.MEETING, start, listOf(TextLine(0, "Shall we start yes fine by me good"))))
        show()
        rule.onNodeWithText("Shall we start?").assertIsDisplayed()
        rule.onNodeWithText("Fine by me").assertIsDisplayed()
        rule.onAllNodesWithText("Speaker 1").assertCountEquals(2)
        rule.onAllNodesWithText("Speaker 2").assertCountEquals(1)
        rule.onAllNodesWithText("Shall we start yes fine by me good").assertCountEquals(0)
    }

    @Test fun aMeetingNotReadYetShowsItsLiveLinesWithoutSpeakers() {
        show()
        fake.start(NoteMode.MEETING)
        fake.setLive("Shall we start")
        rule.settle()
        rule.onNodeWithText("Shall we start").assertIsDisplayed()
        rule.onAllNodesWithText("Speaker 1").assertCountEquals(0)
    }

    @Test fun theLinesKeepFadingAfterTheNoteEnds() {
        show()
        record()
        fake.setLive("Remind me to call")
        rule.waitForIdle()
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        rule.onNodeWithText("Remind me to call").assertIsDisplayed()
        rule.passTime(LineAge.SHOWN_MS + 500)
        rule.settle()
        rule.onAllNodesWithText("Remind me to call").assertCountEquals(0)
    }

    @Test fun theLastWordsThatArriveAfterTheStopOfANoteAreShown() {
        show()
        record()
        fake.setLive("Remind me to call", tentative = "to call")
        rule.waitForIdle()
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        // The last read of the preview comes in a moment after the stop.
        fake.setLive("Remind me to call the plumber.")
        rule.settle()
        rule.onNodeWithText("Remind me to call the plumber.").assertIsDisplayed()
    }

    @Test fun wordsThatMayStillChangeShowAtTheEndOfTheText() {
        show()
        record()
        fake.setLive("Buy milk and bread", tentative = "and bread")
        rule.waitForIdle()
        rule.onNodeWithText("Buy milk and bread").assertIsDisplayed()
        val styled = withTentative("Buy milk", "and bread", SpanStyle(fontStyle = FontStyle.Italic))
        assertEquals(1, styled.spanStyles.size)
        assertEquals("Buy milk ", styled.text.substring(0, styled.spanStyles.single().start))
        assertEquals("and bread", styled.text.substring(styled.spanStyles.single().start))
        // A line without open words is plain, and one of only open words is all slanted.
        assertTrue(withTentative("Buy milk", "", SpanStyle(fontStyle = FontStyle.Italic)).spanStyles.isEmpty())
        assertEquals("and bread", withTentative("", "and bread", SpanStyle(fontStyle = FontStyle.Italic)).text)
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

    @Test fun withoutTheMicrophoneNoNoteStartsUntilItIsGiven() {
        org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(android.Manifest.permission.RECORD_AUDIO)
        show()
        record()
        rule.waitForIdle()
        assertTrue(fake.startCalls.isEmpty())
    }

    @Test fun aNoteStartsAtOnceWithoutTheNotificationPermission() {
        org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        show()
        record()
        rule.waitForIdle()
        assertEquals(1, fake.startCalls.size)
    }

    // The stress sequences.

    @Test fun recordTappedTwiceFastStartsOneNote() = tapFast(2)

    @Test fun recordTappedThreeTimesFastStartsOneNoteAndStopsNothing() = tapFast(3)

    @Test fun recordTappedTenTimesFastStartsOneNote() = tapFast(10)

    @Test fun meetingTappedTenTimesFastStartsOneMeeting() {
        show()
        val button = rule.onNodeWithTag("record meeting")
        rule.tapAtOnce(*Array(10) { button })
        assertEquals(listOf(StartResult.STARTED), fake.startResults)
        assertEquals(listOf(NoteMode.MEETING), fake.startCalls)
        assertEquals(0, fake.stopCalls)
    }

    @Test fun noteAndMeetingTappedInOneFrameStartOnlyTheFirst() {
        show()
        rule.tapAtOnce(rule.onNodeWithTag("record note"), rule.onNodeWithTag("record meeting"))
        assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        assertEquals(1, fake.recordingsStarted)
    }

    /** Every tap sees the screen as it was before the first one, as when the finger is faster than a frame. */
    private fun tapFast(times: Int) {
        show()
        val button = rule.onNodeWithTag("record note")
        rule.tapAtOnce(*Array(times) { button })
        assertEquals("one note is recorded", 1, fake.recordingsStarted)
        assertEquals("the other taps of the burst do nothing", listOf(StartResult.STARTED), fake.startResults)
        assertEquals("the taps never stop the note", 0, fake.stopCalls)
        rule.onNodeWithText("Stop").assertIsDisplayed()
        record()
        rule.waitForIdle()
        assertEquals("a tap after the burst stops the note", 1, fake.stopCalls)
    }

    @Test fun recordTappedTenTimesWithAFrameBetweenEachEndsInAConsistentState() {
        show()
        repeat(10) {
            record()
            rule.waitForIdle()
        }
        // Start, stop, start, stop and so on: ten taps leave the recorder idle with five notes saved.
        assertEquals(5, fake.recordingsStarted)
        assertEquals(5, fake.stopCalls)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        assertEquals(5, fake.noteList().size)
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun startAndStopInOneFrameStartsOnceAndStopsOnce() {
        show()
        val start = rule.onNodeWithTag("record note")
        // The second tap comes before the screen shows the recording, and does nothing.
        rule.tapAtOnce(start, start)
        assertEquals(listOf(StartResult.STARTED), fake.startResults)
        assertTrue(fake.recordingState.value is RecordingState.Recording)
        pauseBetweenTaps()
        val stop = rule.onNodeWithTag("record stop")
        rule.tapAtOnce(stop, stop)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        assertEquals(1, fake.stopCalls)
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun theNoteStartedElsewhereShowsAtOnce() {
        show()
        fake.start(NoteMode.NOTE)
        rule.waitForIdle()
        rule.onNodeWithText("Stop").assertIsDisplayed()
        rule.onAllNodesWithText("Meeting").assertCountEquals(0)
    }

    @Test fun theNoteButtonStartsANote() {
        show()
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
    }

    @Test fun theMeetingButtonStartsAMeetingThatStopsLikeANote() {
        show()
        rule.onNodeWithText("Meeting").performClick()
        rule.waitForIdle()
        assertEquals(listOf(NoteMode.MEETING), fake.startCalls)
        record()
        rule.waitForIdle()
        assertEquals(1, fake.stopCalls)
        assertEquals(NoteMode.MEETING, fake.noteList().single().summary.mode)
        rule.onNodeWithText("Meeting").assertIsDisplayed()
    }

    @Test fun aMeetingWithoutTheMicrophoneStartsOnceItIsGiven() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        org.robolectric.Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO)
        show()
        pauseBetweenTaps()
        rule.onNodeWithTag("record meeting").performClick()
        rule.waitForIdle()
        assertTrue(fake.startCalls.isEmpty())
    }

    @Test fun whileRecordingANoteStopIsInTheMiddle() = stopWhileRecording(NoteMode.NOTE)

    @Test fun whileRecordingAMeetingStopIsInTheMiddle() = stopWhileRecording(NoteMode.MEETING)

    private fun stopWhileRecording(mode: NoteMode) {
        show()
        val meeting = rule.onNodeWithTag("record meeting").getBoundsInRoot()
        val note = rule.onNodeWithTag("record note").getBoundsInRoot()
        pauseBetweenTaps()
        rule.onNodeWithTag(if (mode == NoteMode.NOTE) "record note" else "record meeting").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("record meeting").assertCountEquals(0)
        rule.onAllNodesWithTag("record note").assertCountEquals(0)
        val stop = rule.onNodeWithTag("record stop").getBoundsInRoot()
        near(rule.onRoot().getBoundsInRoot().width / 2, (stop.left + stop.right) / 2)
        near(meeting.left, stop.left)
        near(note.right, stop.right)
        assertEquals(listOf(mode), fake.startCalls)
        assertEquals(0, fake.stopCalls)
    }

    @Test fun theTwoButtonsComeBackWhenTheNoteIsStopped() {
        show()
        record()
        rule.waitForIdle()
        rule.onAllNodesWithText("Meeting").assertCountEquals(0)
        record()
        rule.waitForIdle()
        rule.onNodeWithTag("record meeting").assertIsDisplayed()
        rule.onNodeWithTag("record note").assertIsDisplayed()
    }

    private fun near(expected: Dp, actual: Dp) = assertEquals(expected.value, actual.value, 0.6f)

    /** The two start buttons as one box: from the left edge of Meeting to the right edge of Note. */
    private fun buttonsWidth(): Dp = rule.onNodeWithTag("record note").getBoundsInRoot().right - rule.onNodeWithTag("record meeting").getBoundsInRoot().left

    @Test fun theButtonsFillTheScreenWidthMinusTheMargins() {
        show()
        near(rule.onRoot().getBoundsInRoot().width - 48.dp, buttonsWidth())
        near(77.dp, rule.onNodeWithTag("record note").getBoundsInRoot().height)
        near(77.dp, rule.onNodeWithTag("record meeting").getBoundsInRoot().height)
    }

    @Test @Config(qualifiers = "w412dp-h923dp") fun onAPhoneOf412DpTheButtonsHave24DpAtTheSides12BetweenAndAMarginBelow() {
        show()
        near(364.dp, buttonsWidth())
        val meeting = rule.onNodeWithTag("record meeting").getBoundsInRoot()
        val note = rule.onNodeWithTag("record note").getBoundsInRoot()
        near(24.dp, meeting.left)
        near(24.dp, rule.onRoot().getBoundsInRoot().width - note.right)
        near(12.dp, note.left - meeting.right)
        near(meeting.width, note.width)
        val library = rule.onNodeWithText("Library").getBoundsInRoot()
        assertTrue("there is room between the buttons and the library", library.top - note.bottom >= 16.dp - 1.dp)
    }

    @Test @Config(qualifiers = "w600dp-h900dp") fun onAWideScreenTheButtonsStopAt396() {
        show()
        near(396.dp, buttonsWidth())
        near(12.dp, rule.onNodeWithTag("record note").getBoundsInRoot().left - rule.onNodeWithTag("record meeting").getBoundsInRoot().right)
    }

    @Test @Config(qualifiers = "w412dp-h923dp") fun theLiveWordsTheVoiceBarsAndStopShareOneColumn() {
        show()
        record()
        val words = "Remind me to call the plumber about the leak under the sink before the weekend starts"
        fake.setLive(words)
        rule.waitForIdle()
        val text = rule.onNodeWithText(words).getBoundsInRoot()
        val area = rule.onNodeWithTag("live words").getBoundsInRoot()
        val wave = rule.onNodeWithTag("waveform").getBoundsInRoot()
        val stop = rule.onNodeWithTag("record stop").getBoundsInRoot()
        near(24.dp, stop.left)
        near(stop.left, wave.left)
        near(stop.right, wave.right)
        near(stop.left, area.left)
        near(stop.right, area.right)
        // Each line starts with its time, so the time stamp sits on the column edge and the words follow it.
        near(stop.left, rule.onNodeWithText("0:00").getBoundsInRoot().left)
        assertTrue("the words stay inside the column", text.right <= stop.right + 0.6.dp)
    }

    @Test fun theWaveformSpansTheButtonsAndTheTimerIsCentredAboveThem() {
        show()
        val wave = rule.onNodeWithTag("waveform").getBoundsInRoot()
        val timer = rule.onNodeWithText("00:00").getBoundsInRoot()
        val button = rule.onNodeWithTag("record note").getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()
        near(root.width - 48.dp, wave.width)
        near(rule.onNodeWithTag("record meeting").getBoundsInRoot().left, wave.left)
        near(buttonsWidth(), wave.width)
        near(root.width / 2, (timer.left + timer.right) / 2)
        assertTrue("the waveform is above the timer", wave.bottom <= timer.top)
        assertTrue("the timer is above the buttons", timer.bottom <= button.top)
    }
}
