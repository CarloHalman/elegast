package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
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
        // Most tests are about a note that asks for tags. The default of a new install is tried on its own.
        defaultAction(NoteMode.NOTE)
        LiveLines.shared.clear()
    }

    private fun defaultAction(mode: NoteMode) = setDefaultRecordAction(mode)

    private var models = 0

    private fun show() {
        rule.setScreen { RecordScreen(fake, onLibrary = { libraries++ }, onSettings = { settings++ }, onOpenNote = { opened += it }, onModels = { models++ }) }
        rule.waitForIdle()
    }

    /** The big part of the record button, whatever its state says. */
    private fun record() {
        pauseBetweenTaps()
        rule.onNode(hasText("Note") or hasText("Quick note") or hasText("Stop")).performClick()
    }

    @Test fun idleScreenShowsTheButtonsAndTheMissingModelHint() {
        show()
        rule.onNodeWithText("Note").assertIsDisplayed()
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
        rule.passTime(LineFade.HOLD_MS + LineFade.FADE_MS + 500)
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

    @Test fun everyLineFadesByItsOwnAge() {
        show()
        record()
        fake.setLive("Old line")
        rule.waitForIdle()
        rule.passTime(5_000)
        rule.settle()
        fake.setLive("Old line\n\nNew line")
        rule.settle()
        rule.onNodeWithText("Old line").assertIsDisplayed()
        rule.onNodeWithText("New line").assertIsDisplayed()
        // The old line is 13 s old and gone, the new one is 8 s old and still there.
        rule.passTime(8_000)
        rule.settle()
        rule.onAllNodesWithText("Old line").assertCountEquals(0)
        rule.onNodeWithText("New line").assertIsDisplayed()
        rule.passTime(5_000)
        rule.settle()
        rule.onAllNodesWithText("New line").assertCountEquals(0)
    }

    @Test fun theLinesKeepFadingAfterTheNoteEnds() {
        defaultAction(NoteMode.QUICK)
        show()
        record()
        fake.setLive("Remind me to call")
        rule.waitForIdle()
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        rule.onNodeWithText("Remind me to call").assertIsDisplayed()
        rule.passTime(LineFade.HOLD_MS + LineFade.FADE_MS + 500)
        rule.settle()
        rule.onAllNodesWithText("Remind me to call").assertCountEquals(0)
    }

    @Test fun theLastWordsThatArriveAfterTheStopOfAQuickNoteAreShown() {
        defaultAction(NoteMode.QUICK)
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

    @Test fun theMeetingEntryOfTheMenuIsEnabled() {
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.waitForIdle()
        rule.menuItem("Meeting").assertIsDisplayed()
        rule.menuItem("Meeting").assertIsEnabled()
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

    @Test fun aNewInstallHasQuickNoteOnTheBigButtonAndTheMenuOffersTheOtherTwo() {
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("record", 0).edit().clear().commit()
        show()
        rule.onNodeWithText("Quick note").assertIsDisplayed()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.waitForIdle()
        rule.menuItem("Note").assertIsDisplayed().assertIsEnabled()
        rule.menuItem("Meeting").assertIsDisplayed().assertIsEnabled()
        rule.onAllNodesWithText("Quick note").assertCountEquals(1)
    }

    @Test fun theMenuOffersTheOtherModesAndNotTheDefaultOne() {
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.waitForIdle()
        rule.menuItem("Quick note").assertIsDisplayed().assertIsEnabled()
        rule.menuItem("Meeting").assertIsDisplayed().assertIsEnabled()
        rule.onAllNodesWithContentDescription("Last used").assertCountEquals(0)
        assertEquals("the default action is on the big button, not in the menu", 0, rule.onAllNodes(hasText("Note") and hasAnyAncestor(isPopup())).fetchSemanticsNodes().size)
    }

    @Test fun theBigPartStartsTheDefaultAction() {
        defaultAction(NoteMode.QUICK)
        show()
        rule.onNodeWithText("Quick note").assertIsDisplayed()
        record()
        assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals("a quick note has no tag step", null, fake.tagPrompt.value)
    }

    @Test fun aModeChosenInTheMenuStartsAtOnceAndTheButtonKeepsItsDefault() {
        defaultAction(NoteMode.QUICK)
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.menuItem("Note").performClick()
        rule.waitForIdle()
        assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        assertEquals(NoteMode.QUICK, RecordPrefs(ApplicationProvider.getApplicationContext<Application>()).defaultAction)
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals("a note gets the tag step", "note-1", fake.tagPrompt.value)
    }

    @Test fun theDefaultActionIsReadForTheWidgets() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        defaultAction(NoteMode.NOTE)
        assertEquals(NoteMode.NOTE, RecordPrefs(context).defaultAction)
        RecordPrefs(context).defaultAction = NoteMode.MEETING
        assertEquals(NoteMode.MEETING, RecordPrefs(context).defaultAction)
    }

    @Test fun theMeetingEntryStartsAMeeting() {
        show()
        rule.onNodeWithContentDescription("More note types").performClick()
        rule.menuItem("Meeting").performClick()
        rule.waitForIdle()
        assertEquals(listOf(NoteMode.MEETING), fake.startCalls)
        pauseBetweenTaps()
        record()
        rule.waitForIdle()
        assertEquals("a meeting gets the tag step", "note-1", fake.tagPrompt.value)
    }

    @Test fun whileRecordingAQuickNoteHasNoArrowAndStopIsInTheMiddle() = noArrowWhileRecording(NoteMode.QUICK)

    @Test fun whileRecordingANoteHasNoArrowAndStopIsInTheMiddle() = noArrowWhileRecording(NoteMode.NOTE)

    @Test fun whileRecordingAMeetingHasNoArrowAndStopIsInTheMiddle() = noArrowWhileRecording(NoteMode.MEETING)

    private fun noArrowWhileRecording(mode: NoteMode) {
        run {
            val f = FakeElegast()
            defaultAction(mode)
            rule.setScreen { RecordScreen(f, onLibrary = {}, onSettings = {}) }
            rule.waitForIdle()
            val arrow = rule.onNodeWithContentDescription("More note types").getBoundsInRoot()
            val middle = rule.onRoot().getBoundsInRoot().width / 2
            val label = when (mode) { NoteMode.QUICK -> "Quick note"; NoteMode.NOTE -> "Note"; NoteMode.MEETING -> "Meeting" }
            // Icon and label are in the middle of the whole button, not of the part left of the arrow (allowing for the width of the other label).
            assertEquals("$mode: idle group in the middle", middle.value, (groupLeft() + rule.onNode(hasText(label), useUnmergedTree = true).getBoundsInRoot().right).value / 2, 8f)
            pauseBetweenTaps()
            rule.onNode(hasText(label) or hasText("Stop")).performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Stop").assertExists()
            rule.onAllNodesWithContentDescription("More note types").assertCountEquals(0)
            val stop = rule.onNodeWithTag("record button").getBoundsInRoot()
            val root = rule.onRoot().getBoundsInRoot()
            near(root.width / 2, (stop.left + stop.right) / 2)
            assertTrue("$mode: the arrow's place is not part of Stop", stop.right <= arrow.left)
            pauseBetweenTaps()
            rule.onRoot().performTouchInput { click(Offset(((arrow.left + arrow.right) / 2).toPx(), ((arrow.top + arrow.bottom) / 2).toPx())) }
            rule.waitForIdle()
            assertEquals("$mode: a tap where the arrow was does not stop", emptyList<Boolean>(), f.stopCalls)
            assertEquals("$mode: and does not open the tag step", null, f.tagPrompt.value)
            assertEquals(1, f.startCalls.size)
        }
    }

    @Test fun theArrowAndTheMenuComeBackWhenTheNoteIsStopped() {
        defaultAction(NoteMode.QUICK)
        show()
        record()
        rule.waitForIdle()
        rule.onAllNodesWithContentDescription("More note types").assertCountEquals(0)
        record()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("More note types").assertIsDisplayed()
        rule.onAllNodesWithText("Meeting").assertCountEquals(0)
    }

    private fun groupLeft(): Dp = rule.onNode(hasTestTag("record button icon"), useUnmergedTree = true).getBoundsInRoot().left

    private fun near(expected: Dp, actual: Dp) = assertEquals(expected.value, actual.value, 0.6f)

    /** The record button as one box: the big part and the arrow part. */
    private fun buttonWidth(): Dp = rule.onNodeWithText("Note").getBoundsInRoot().width + rule.onNodeWithContentDescription("More note types").getBoundsInRoot().width

    @Test fun theButtonFillsTheScreenWidthMinusTheMargins() {
        show()
        near(rule.onRoot().getBoundsInRoot().width - 48.dp, buttonWidth())
        near(77.dp, rule.onNodeWithText("Note").getBoundsInRoot().height)
    }

    @Test @Config(qualifiers = "w412dp-h923dp") fun onAPhoneOf412DpTheButtonHas24DpAtTheSidesAndAMarginBelow() {
        show()
        near(364.dp, buttonWidth())
        near(24.dp, rule.onNodeWithText("Note").getBoundsInRoot().left)
        near(24.dp, rule.onRoot().getBoundsInRoot().width - rule.onNodeWithContentDescription("More note types").getBoundsInRoot().right)
        val button = rule.onNodeWithText("Note").getBoundsInRoot()
        val library = rule.onNodeWithText("Library").getBoundsInRoot()
        assertTrue("there is room between the button and the library", library.top - button.bottom >= 16.dp - 1.dp)
    }

    @Test @Config(qualifiers = "w600dp-h900dp") fun onAWideScreenTheButtonStopsAt396() {
        show()
        near(396.dp, buttonWidth())
    }

    @Test fun theWaveformSpansTheButtonAndTheTimerIsCentredAboveIt() {
        show()
        val wave = rule.onNodeWithTag("waveform").getBoundsInRoot()
        val timer = rule.onNodeWithText("00:00").getBoundsInRoot()
        val button = rule.onNodeWithContentDescription("More note types").getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()
        near(root.width - 48.dp, wave.width)
        near(rule.onNodeWithText("Note").getBoundsInRoot().left, wave.left)
        near(buttonWidth(), wave.width)
        near(root.width / 2, (timer.left + timer.right) / 2)
        assertTrue("the waveform is above the timer", wave.bottom <= timer.top)
        assertTrue("the timer is above the button", timer.bottom <= button.top)
    }
}
