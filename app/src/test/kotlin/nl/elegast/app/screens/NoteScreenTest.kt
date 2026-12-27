package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.FailureReason
import nl.elegast.core.Note
import nl.elegast.core.NoteMode
import nl.elegast.core.NotePart
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import nl.elegast.core.Segment
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class NoteScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    private val exported = mutableListOf<List<String>>()

    private fun show(id: String = "n1") {
        rule.setScreen { NoteScreen(fake, id, onBack = { backs++ }, onExport = { exported += it }) }
        rule.waitForIdle()
    }

    @Test fun showsTitleFactsTagsAndText() {
        fake.setNotes(testNote("n1", "Call the plumber", text = "Call the plumber about the leak", tags = listOf("home", "urgent"), language = "nl"))
        show()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(1)
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
        rule.onNodeWithText("home").assertIsDisplayed()
        rule.onNodeWithText("urgent").assertIsDisplayed()
        rule.onNodeWithText("Dutch").assertIsDisplayed()
        rule.onNodeWithText("Quick").assertIsDisplayed()
        rule.onNodeWithText("00:12").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "nl") fun theLanguageIsNamedInTheScreenLanguage() {
        fake.setNotes(testNote("n1", "Call the plumber", language = "en"))
        show()
        rule.onNodeWithText("Engels").assertIsDisplayed()
    }

    @Test fun aNoteWithoutSpeechSaysSoInTheTitle() {
        fake.setNotes(testNote("n1", "", text = ""))
        show()
        rule.onNodeWithText("(no speech)").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "nl") fun aNoteWithoutSpeechSaysSoInDutch() {
        fake.setNotes(testNote("n1", "", text = ""))
        show()
        rule.onNodeWithText("(geen spraak)").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "es") fun aNoteWithoutSpeechSaysSoInSpanish() {
        fake.setNotes(testNote("n1", "", text = ""))
        show()
        rule.onNodeWithText("(sin voz)").assertIsDisplayed()
    }

    @Test fun anUnknownNoteSaysItIsNotThereAndDisablesTheActions() {
        show("missing")
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("This note is not there any more").assertIsDisplayed()
        rule.onNodeWithContentDescription("More actions").assertIsNotEnabled()
    }

    @Test fun aNoteThatIsLoadingSaysSoAndThenShowsItself() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fake.noteGate = gate
        fake.setNotes(testNote("n1", "Call the plumber", text = "Call the plumber about the leak"))
        show()
        rule.onNodeWithText("Loading").assertIsDisplayed()
        rule.onAllNodesWithText("This note is not there any more").assertCountEquals(0)
        gate.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
        rule.onAllNodesWithText("Loading").assertCountEquals(0)
    }

    @Test fun paragraphsShowTheirTimeAndSpeaker() {
        val two = Note(
            testNote("n1", "Two parts", durationMs = 3_700_000).summary,
            listOf(Segment(0, 0, 5_000, "Anna", "First part"), Segment(1, 65_000, 70_000, null, "Second part")),
        )
        fake.setNotes(two)
        show()
        rule.onNodeWithText("First part").assertIsDisplayed()
        rule.onNodeWithText("Second part").assertIsDisplayed()
        rule.onNodeWithText("Anna").assertIsDisplayed()
        // The note is over an hour long, so the times carry an hour.
        rule.onNodeWithText("0:00:00").assertIsDisplayed()
    }

    @Test fun meetingParagraphsShowTheirSpeakerLabelNextToTheTime() {
        val talk = Note(
            testNote("m1", "Standup", mode = NoteMode.MEETING).summary,
            listOf(Segment(0, 0, 5_000, "Speaker 1", "Shall we start"), Segment(1, 6_000, 9_000, "Speaker 2", "Yes please"), Segment(2, 10_000, 12_000, "Speaker 1", "Good")),
        )
        fake.setNotes(talk)
        show("m1")
        rule.onNodeWithText("Shall we start").assertIsDisplayed()
        rule.onNodeWithText("Yes please").assertIsDisplayed()
        rule.onAllNodesWithText("Speaker 1").assertCountEquals(2)
        rule.onAllNodesWithText("Speaker 2").assertCountEquals(1)
    }

    @Test fun aSpeakerWithAnotherNameIsShownAsItIs() {
        val talk = Note(
            testNote("m1", "Standup", mode = NoteMode.MEETING).summary,
            listOf(Segment(0, 0, 5_000, "Anna", "Shall we start"), Segment(1, 6_000, 9_000, "Speaker 2", "Yes please")),
        )
        fake.setNotes(talk)
        show("m1")
        rule.onNodeWithText("Anna").assertIsDisplayed()
        rule.onNodeWithText("Speaker 2").assertIsDisplayed()
    }

    @Test fun aMeetingSavedWithoutLabelsSaysWhy() {
        fake.setNotes(testNote("m1", "Standup", mode = NoteMode.MEETING, error = "The text has no speaker labels: the speaker models are not on the phone", errorReason = FailureReason.NO_SPEAKER_LABELS))
        show("m1")
        rule.onNodeWithText("The text has no speaker labels").assertIsDisplayed()
    }

    @Test fun aNoteThatStoppedTheAppSaysHowOften() {
        fake.setNotes(testNote("n1", "Broken", NoteStatus.FAILED, text = "", error = "The transcription stopped the app 2 times.", errorReason = FailureReason.TRANSCRIPTION_CRASHED, errorCount = 2))
        show("n1")
        rule.onNodeWithText("The transcription stopped the app 2 times. Retry it, or delete the note.").assertIsDisplayed()
    }

    @Test fun statesWithoutTextExplainThemselves() {
        fake.setNotes(
            testNote("done", "Silent", NoteStatus.DONE, text = ""),
            testNote("fail", "Broken", NoteStatus.FAILED, text = "", error = "No model"),
            testNote("wait", "Waiting", NoteStatus.TRANSCRIBING, text = ""),
        )
        show("done")
        rule.onNodeWithText("No words were heard in this note.").assertIsDisplayed()
    }

    @Test fun aFailedNoteCanBeRetried() {
        fake.setNotes(testNote("fail", "Broken", NoteStatus.FAILED, text = "", error = "No model"))
        show("fail")
        rule.onNodeWithText("Something went wrong").assertIsDisplayed()
        rule.onNodeWithText("This note could not be transcribed. The recording is kept. Use the retry button.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Try the transcription again").performClick()
        assertEquals(listOf("fail"), fake.retried)
    }

    @Test fun aNoteInTheQueueSaysTheWordsComeLater() {
        fake.setNotes(testNote("wait", "Waiting", NoteStatus.TRANSCRIBING, text = ""))
        show("wait")
        rule.onNodeWithText("The words will appear here when the transcription is done.").assertIsDisplayed()
        rule.onNodeWithText("transcribing").assertIsDisplayed()
    }

    @Test fun meetingNoteShowsItsMode() {
        fake.setNotes(testNote("m", "Standup", mode = NoteMode.MEETING))
        show("m")
        rule.onNodeWithText("Meeting").assertIsDisplayed()
    }

    @Test fun exportSendsTheNoteId() {
        fake.setNotes(testNote("n1", "Note"))
        show()
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Export").performClick()
        assertEquals(listOf(listOf("n1")), exported)
    }

    @Test fun deleteAsksFirstAndThenGoesBack() {
        fake.setNotes(testNote("n1", "Note"))
        show()
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete this note?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<List<String>>(), fake.deleted)
        assertEquals(0, backs)
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(listOf("n1")), fake.deleted)
        assertEquals(1, backs)
    }

    @Test fun aNoteDeletedWhileOpenDoesNotCrash() {
        fake.setNotes(testNote("n1", "Note"))
        show()
        fake.delete(listOf("n1"))
        rule.waitForIdle()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun aVeryLongTitleAndTagStayInside() {
        val long = "word".repeat(300)
        fake.setNotes(testNote("n1", long, tags = listOf(long)))
        show()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.onNodeWithContentDescription("More actions").assertIsDisplayed()
    }

    @Test fun backArrowGoesBack() {
        fake.setNotes(testNote("n1", "Note"))
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun aNoteModeHasItsOwnName() {
        fake.setNotes(testNote("m", "Standup", mode = NoteMode.NOTE))
        show("m")
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun tagsCanBeAddedLaterFromTheNote() {
        fake.setNotes(testNote("n1", "Plans", tags = listOf("home")))
        show()
        rule.onNodeWithText("Add tags").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("work ideas")
        rule.onNodeWithText("Add").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("n1", "work ideas", emptyList<String>())), fake.finishTaggingCalls)
        rule.onNodeWithText("work").assertIsDisplayed()
        rule.onNodeWithText("home").assertIsDisplayed()
    }

    @Test fun tagsCanBeTickedLaterFromTheNote() {
        fake.setTags(testTag("t1", "work"))
        fake.setNotes(testNote("n1", "Plans", tags = listOf("home")))
        show()
        rule.onNodeWithText("Add tags").performClick()
        rule.onNodeWithText("work").performClick()
        rule.onNodeWithText("Add").performClick()
        assertEquals(listOf(Triple("n1", "", listOf("t1"))), fake.finishTaggingCalls)
    }

    @Test fun exportAndDeleteLiveOnlyInTheMenu() {
        fake.setNotes(testNote("n1", "Note"))
        show()
        rule.onAllNodesWithText("Export").assertCountEquals(0)
        rule.onAllNodesWithText("Delete").assertCountEquals(0)
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Export").assertIsDisplayed()
        rule.onNodeWithText("Delete").assertIsDisplayed()
    }

    @Test fun anAudioBarShowsOnlyWhenTheAudioIsKept() {
        fake.setNotes(
            testNote("kept", "Kept", audioPath = "/data/none/kept.ogg"),
            testNote("none", "None"),
            testNote("gone", "Gone", audioRemoved = true),
        )
        show("kept")
        rule.onNodeWithContentDescription("Play audio").assertIsDisplayed()
        rule.onNodeWithContentDescription("Play audio").assertIsNotEnabled()
    }

    @Test fun noAudioBarWithoutAudio() {
        fake.setNotes(testNote("none", "None"), testNote("gone", "Gone", audioRemoved = true))
        show("none")
        rule.onAllNodesWithContentDescription("Play audio").assertCountEquals(0)
    }

    @Test fun noAudioBarWhenTheAudioWasDeleted() {
        fake.setNotes(testNote("gone", "Gone", audioRemoved = true, audioPath = "/data/none/gone.ogg"))
        show("gone")
        rule.onAllNodesWithContentDescription("Play audio").assertCountEquals(0)
        rule.onNodeWithText("audio deleted").assertIsDisplayed()
    }

    private fun twoParagraphs() = Note(
        testNote("n1", "Two parts").summary,
        listOf(Segment(0, 0, 5_000, "Anna", "First part"), Segment(1, 65_000, 70_000, null, "Second part")),
    )

    @Test fun aNoteCanBeRewrittenByHandAndNothingSaysItWasEdited() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("Second part, fixed")
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        assertEquals(listOf("n1" to mapOf(1 to "Second part, fixed")), fake.edits)
        rule.onNodeWithText("Second part, fixed").assertIsDisplayed()
        rule.onNodeWithText("First part").assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.onAllNodesWithText("edited", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test fun savingWithoutAChangeSendsNothing() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<Any>(), fake.edits)
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test fun cancelAfterATypedChangeAsksAndKeepsTheOldTextOnDiscard() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Something else")
        rule.onNodeWithContentDescription("Cancel editing").performClick()
        rule.onNodeWithText("Discard your changes?").assertIsDisplayed()
        // Keep editing first: the typed text is still there.
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Something else").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel editing").performClick()
        rule.onNodeWithText("Discard").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<Any>(), fake.edits)
        rule.onNodeWithText("First part").assertIsDisplayed()
        rule.onAllNodesWithText("Something else").assertCountEquals(0)
    }

    @Test fun cancelWithoutAChangeLeavesAtOnce() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onNodeWithContentDescription("Cancel editing").performClick()
        rule.onAllNodesWithText("Discard your changes?").assertCountEquals(0)
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test fun anEmptiedParagraphIsSentBlankAndDisappears() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("")
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        assertEquals(listOf("n1" to mapOf(1 to "")), fake.edits)
        rule.onAllNodesWithText("Second part").assertCountEquals(0)
    }

    @Test fun aFailedSaveKeepsTheEditOpenWithTheTypedText() {
        fake.setNotes(twoParagraphs())
        fake.editResult = false
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Typed text")
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The text could not be saved. The note is unchanged.").assertIsDisplayed()
        rule.onNodeWithText("Typed text").assertIsDisplayed()
    }

    @Test fun aSaveThatThrowsAnErrorKeepsTheEditOpenAndSaysSo() {
        fake.setNotes(twoParagraphs())
        fake.editThrows = true
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Typed text")
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The text could not be saved. The note is unchanged.").assertIsDisplayed()
        rule.onNodeWithText("Typed text").assertIsDisplayed()
        // The save button works again.
        rule.onNodeWithContentDescription("Save text").assertIsEnabled()
    }

    @Test fun aFailedSaveCanBeTriedAgainAndThenClosesTheEdit() {
        fake.setNotes(twoParagraphs())
        fake.editResult = false
        show()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Typed text")
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("The text could not be saved. The note is unchanged.").assertIsDisplayed()
        fake.editResult = true
        rule.onNodeWithContentDescription("Save text").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("The text could not be saved. The note is unchanged.").assertCountEquals(0)
        rule.onNodeWithContentDescription("Edit text").assertIsDisplayed()
        rule.onNodeWithText("Typed text").assertIsDisplayed()
        assertEquals(2, fake.edits.size)
    }

    private fun noEditFor(note: Note) {
        fake.setNotes(note)
        show(note.summary.id)
        rule.onAllNodesWithContentDescription("Edit text").assertCountEquals(0)
    }

    @Test fun aNoteInTheQueueCannotBeEdited() = noEditFor(testNote("wait", "Waiting", NoteStatus.TRANSCRIBING, text = ""))

    @Test fun aFailedNoteCannotBeEdited() = noEditFor(testNote("fail", "Broken", NoteStatus.FAILED, text = ""))

    @Test fun aNoteWithoutTextCannotBeEdited() = noEditFor(testNote("empty", "Silent", NoteStatus.DONE, text = ""))

    // Recording more into a note

    @Test fun aDoneNoteCanTakeMoreAndShowsTheRecordingUnderTheText() {
        grantRecordPermissions()
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Record more").performClick()
        rule.waitForIdle()
        assertEquals(listOf("n1"), fake.appendCalls)
        rule.onNodeWithText("Adding to this note").assertIsDisplayed()
        // While it records, no second recording can start from here.
        rule.onNodeWithContentDescription("Record more").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Stop and add to the note").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), fake.stopCalls)
        rule.onAllNodesWithText("Adding to this note").assertCountEquals(0)
        rule.onNodeWithText("Adding the new recording", substring = true).assertExists()
    }

    @Test fun withoutTheMicrophoneTheNoteAsksAndStartsNothing() {
        fake.setNotes(twoParagraphs())
        show()
        rule.onNodeWithContentDescription("Record more").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), fake.appendCalls)
    }

    @Test fun aNoteThatIsNotDoneHasNoRecordMore() {
        fake.setNotes(testNote("wait", "Waiting", NoteStatus.TRANSCRIBING, text = ""))
        show("wait")
        rule.onAllNodesWithContentDescription("Record more").assertCountEquals(0)
    }

    @Test fun aRecordingOfAnotherNoteLeavesRecordMoreOff() {
        fake.setNotes(twoParagraphs())
        fake.setRecording(RecordingState.Recording("other", 0, NoteMode.NOTE))
        show()
        rule.onNodeWithContentDescription("Record more").assertIsNotEnabled()
        rule.onAllNodesWithText("Adding to this note").assertCountEquals(0)
    }

    @Test fun aFailedAddedRecordingSaysWhyAndCanBeTriedAgain() {
        fake.setNotes(twoParagraphs().copy(parts = listOf(NotePart("p1", NoteStatus.FAILED, "write failed", 2_000, "/data/none/p1.ogg", FailureReason.NO_SPACE))))
        show()
        rule.onNodeWithText("The added recording could not be read: Not enough free storage").assertIsDisplayed()
        rule.onNodeWithText("Try the added recording again").performClick()
        assertEquals(listOf("p1"), fake.retried)
        rule.onNodeWithText("First part").assertIsDisplayed()
    }

    @Test fun theLengthAndAudioCountEveryAddedRecording() {
        fake.setNotes(twoParagraphs().copy(parts = listOf(NotePart("p1", NoteStatus.DONE, null, 8_000, "/data/none/p1.ogg"))))
        show()
        // 12 seconds of the note and 8 of the part.
        rule.onNodeWithText("00:20").assertIsDisplayed()
        rule.onNodeWithContentDescription("Play audio").assertIsDisplayed()
    }

    // The note screen does not jump into edit mode (#68)

    @Test fun aParagraphKeepsItsPlaceAndWidthWhenEditingStarts() {
        fake.setNotes(twoParagraphs())
        show()
        val before = rule.onNodeWithText("Second part").getBoundsInRoot()
        rule.onNodeWithContentDescription("Edit text").performClick()
        rule.waitForIdle()
        val field = rule.onNode(hasSetTextAction() and hasText("Second part"))
        assertSameBounds("paragraph", before, field.getBoundsInRoot(), checkSize = false)
        val after = field.getBoundsInRoot()
        assertEquals((before.right - before.left).value, (after.right - after.left).value, 0.1f)
    }

    @Test fun theFactsScrollWithTheText() {
        fake.setNotes(twoParagraphs())
        show()
        val facts = rule.onNodeWithText("Quick").getBoundsInRoot()
        val text = rule.onNodeWithText("First part").getBoundsInRoot()
        // Both are in the one scrolling list: the facts sit right above the first paragraph.
        assertEquals(true, facts.bottom < text.top)
    }

    @Test fun theEndOfTheTranscriptionChangesOnlyTheStateWord() {
        fake.setNotes(testNote("n1", "Later", NoteStatus.TRANSCRIBING, text = "", language = null))
        show()
        val add = rule.onNodeWithText("Add tags").getBoundsInRoot()
        fake.setNotes(testNote("n1", "Later", NoteStatus.DONE, text = "", language = "en"))
        rule.waitForIdle()
        assertSameBounds("add tags", add, rule.onNodeWithText("Add tags").getBoundsInRoot(), checkSize = false)
    }

    // A failed tag add shows where it was made (#112)

    @Test fun aTagSaveThatFailedForThisNoteShowsOnTheNoteScreen() {
        fake.setNotes(twoParagraphs())
        show()
        fake.setTagSaveFailure(nl.elegast.core.TagSaveFailure("n1", "work", emptyList(), "database or disk is full", FailureReason.NO_SPACE))
        rule.waitForIdle()
        rule.onNodeWithText("Tags not saved").assertIsDisplayed()
        rule.onNodeWithText("Reason: Not enough free storage").assertIsDisplayed()
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }

    @Test fun aTagSaveThatFailedForAnotherNoteIsNotShownHere() {
        fake.setNotes(twoParagraphs())
        show()
        fake.setTagSaveFailure(nl.elegast.core.TagSaveFailure("other", "work", emptyList(), "database or disk is full", FailureReason.NO_SPACE))
        rule.waitForIdle()
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }
}
