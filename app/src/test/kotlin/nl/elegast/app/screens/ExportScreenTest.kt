package nl.elegast.app.screens

import nl.elegast.app.*
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportScreenTest {
    @get:Rule val rule = createMainThreadComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    private val messages = mutableListOf<String>()

    private fun show(ids: List<String>?) {
        rule.setScreen { ExportScreen(fake, ids, onBack = { backs++ }, onMessage = { messages += it }) }
        rule.waitForIdle()
    }

    private fun markdown() = rule.onAllNodes(isToggleable())[0]
    private fun audio() = rule.onAllNodes(isToggleable())[1]

    @Test fun oneNoteShowsItsFactsAndExportsWithBothSwitchesOn() {
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        rule.onNodeWithText("Call the plumber").assertIsDisplayed()
        rule.onNodeWithText("Ogg Opus audio").assertIsDisplayed()
        rule.onNodeWithText("One .md file").assertIsDisplayed()
        markdown().assertIsOn()
        audio().assertIsOn()
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ExportSelection.Notes(listOf("n1")) to ExportOptions(markdown = true, audio = true)), fake.exportCalls)
        assertEquals(listOf("There are no notes to export"), messages)
    }

    @Test fun oneNoteShowsTheLengthWithItsAddedRecordings() {
        fake.setNotes(testNote("n1", "Call the plumber", durationMs = 4_000).let { it.copy(summary = it.summary.copy(totalDurationMs = 65_000)) })
        show(listOf("n1"))
        rule.onNodeWithText("01:05").assertIsDisplayed()
        rule.onAllNodesWithText("00:04").assertCountEquals(0)
    }

    @Test fun theButtonWaitsWhileTheExportRunsAndThenWorksAgain() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fake.exportGate = gate
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Preparing the export").assertIsDisplayed()
        rule.onNodeWithText("Export this note").assertIsNotEnabled()
        // A second tap while it runs does not start a second export.
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.exportCalls.size)
        gate.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("Export this note").assertIsEnabled()
        rule.onAllNodesWithText("Preparing the export").assertCountEquals(0)
    }

    @Test fun anExportThatCrashesShowsAMessageInsteadOfClosingTheApp() {
        fake.exportThrows = IllegalStateException("boom")
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Something went wrong"), messages)
        rule.onNodeWithText("Export this note").assertIsEnabled()
    }

    @Test fun audioCanBeLeftOut() {
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        audio().performClick()
        rule.waitForIdle()
        audio().assertIsOff()
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(ExportOptions(markdown = true, audio = false), fake.exportCalls.single().second)
    }

    @Test fun markdownCanBeLeftOutWhenAudioIsOn() {
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        markdown().performClick()
        rule.waitForIdle()
        markdown().assertIsOff()
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(ExportOptions(markdown = false, audio = true), fake.exportCalls.single().second)
    }

    @Test fun atLeastOneSwitchStaysOn() {
        fake.setNotes(testNote("n1", "Call the plumber"))
        show(listOf("n1"))
        markdown().performClick()
        rule.waitForIdle()
        audio().assertIsNotEnabled()
        markdown().assertIsEnabled().performClick()
        rule.waitForIdle()
        audio().performClick()
        rule.waitForIdle()
        markdown().assertIsNotEnabled()
        audio().assertIsOff()
        markdown().assertIsOn()
    }

    @Test fun notesWithoutKeptAudioOnlyGiveText() {
        fake.setNotes(testNote("n1", "Call the plumber", audioRemoved = true))
        show(listOf("n1"))
        rule.onNodeWithText("No audio is kept for this note").assertIsDisplayed()
        audio().assertIsOff().assertIsNotEnabled()
        markdown().assertIsOn().assertIsNotEnabled()
        rule.onNodeWithText("Export this note").performClick()
        rule.waitForIdle()
        assertEquals(ExportOptions(markdown = true, audio = false), fake.exportCalls.single().second)
    }

    @Test fun aSelectionCountsTheNotesWithAudio() {
        fake.setNotes(
            testNote("n1", "First note"),
            testNote("n2", "Second note", audioRemoved = true),
            testNote("n3", "Third note"),
        )
        show(listOf("n1", "n2"))
        rule.onNodeWithText("2 notes selected").assertIsDisplayed()
        rule.onNodeWithText("Ogg Opus audio").assertIsDisplayed()
        rule.onAllNodesWithText("2", substring = false).assertCountEquals(1)
        rule.onAllNodesWithText("1", substring = false).assertCountEquals(1)
        rule.onAllNodesWithText("1 of 2 have audio").assertCountEquals(0)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("2 notes, ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("2 notes, 523 B").assertIsDisplayed()
        rule.onNodeWithText("Change").performClick()
        assertEquals(1, backs)
        rule.onNodeWithText("Export 2 notes").performClick()
        rule.waitForIdle()
        assertEquals(ExportSelection.Notes(listOf("n1", "n2")), fake.exportCalls.single().first)
    }

    @Test fun notesNotTranscribedYetAreAllowedAndSaid() {
        fake.setNotes(testNote("n1", "First note"), testNote("n2", "", NoteStatus.PENDING, text = ""))
        show(listOf("n1", "n2"))
        rule.onNodeWithText("1 note is not transcribed yet. It is marked in the file.").assertIsDisplayed()
        rule.onNodeWithText("Export 2 notes").assertIsEnabled()
    }

    @Test fun aMassExportWithoutFiltersTakesEverything() {
        fake.setNotes(testNote("n1", "First note"), testNote("n2", "Second note", mode = NoteMode.NOTE))
        show(null)
        rule.onNodeWithText("2 notes match").assertIsDisplayed()
        rule.onNodeWithText("Export 2 notes").performClick()
        rule.waitForIdle()
        assertEquals(ExportSelection.Everything to ExportOptions(markdown = true, audio = true), fake.exportCalls.single())
    }

    @Test fun aMassExportFollowsTheFilters() {
        fake.setNotes(
            testNote("n1", "First note", mode = NoteMode.MEETING, language = "nl"),
            testNote("n2", "Second note", mode = NoteMode.NOTE),
            testNote("n3", "Third note", mode = NoteMode.NOTE, language = "nl"),
        )
        show(null)
        rule.onNodeWithText("3 notes match").assertIsDisplayed()
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 notes match").assertIsDisplayed()
        rule.onNodeWithText("Dutch").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 note matches").assertIsDisplayed()
        rule.onAllNodesWithText("Export this note").assertCountEquals(0)
        rule.onNodeWithText("Export 1 note").performClick()
        rule.waitForIdle()
        val (selection, _) = fake.exportCalls.single()
        assertEquals(ExportSelection.Matching(NoteFilter(modes = setOf(NoteMode.NOTE), languages = setOf("nl"))), selection)
    }

    @Test fun modeAndLanguageChipsToggleEachOnItsOwnAndHaveNoAllChip() {
        fake.setNotes(
            testNote("n1", "First note"),
            testNote("n2", "Second note", mode = NoteMode.NOTE),
            testNote("n3", "Third note", mode = NoteMode.MEETING),
        )
        show(null)
        rule.onAllNodesWithText("All").assertCountEquals(0)
        rule.onNodeWithText("3 notes match").assertIsDisplayed()
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 notes match").assertIsDisplayed()
        rule.onNodeWithText("Meeting").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("3 notes match").assertIsDisplayed()
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 note matches").assertIsDisplayed()
        rule.onNodeWithText("Meeting").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("3 notes match").assertIsDisplayed()
    }

    @Test fun severalLanguagesCanBeTickedAtOnce() {
        fake.setNotes(
            testNote("n1", "First note", language = "en"),
            testNote("n2", "Second note", language = "nl"),
            testNote("n3", "Third note", language = "de"),
        )
        show(null)
        rule.onNodeWithText("Dutch").performClick()
        rule.onNodeWithText("English").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 notes match").assertIsDisplayed()
        rule.onNodeWithText("Export 2 notes").performClick()
        rule.waitForIdle()
        assertEquals(ExportSelection.Matching(NoteFilter(languages = setOf("nl", "en"))), fake.exportCalls.single().first)
    }

    @Test fun anEmptyMassExportCannotStart() {
        show(null)
        rule.onNodeWithText("No notes to export").assertIsDisplayed()
        rule.onNode(hasText("Export") and hasClickAction()).assertIsNotEnabled()
        assertTrue(fake.exportCalls.isEmpty())
    }

    @Test fun backArrowGoesBack() {
        show(null)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun eachIncludeRowShowsItsSizeAndHowManyNotesItCovers() {
        val a = java.io.File.createTempFile("aud1", ".ogg").apply { writeBytes(ByteArray(1_000)); deleteOnExit() }
        val b = java.io.File.createTempFile("aud2", ".ogg").apply { writeBytes(ByteArray(2_000)); deleteOnExit() }
        fake.setNotes(
            testNote("n1", "First note", audioPath = a.path),
            testNote("n2", "Second note", audioPath = b.path),
            testNote("n3", "Third note", audioRemoved = true),
        )
        show(null)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Text \u00b7", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Text \u00b7 784 B").assertIsDisplayed()
        rule.onNodeWithText("Audio \u00b7 3", substring = true).assertIsDisplayed()
        rule.onNodeWithText("One .md file per note").assertIsDisplayed()
        rule.onNodeWithText("Ogg Opus audio").assertIsDisplayed()
        rule.onNodeWithText("3", substring = false).assertIsDisplayed()
        rule.onNodeWithText("2", substring = false).assertIsDisplayed()
        rule.onNodeWithText("3 notes, 3", substring = true).assertIsDisplayed()
        rule.onAllNodesWithText("(", substring = true).assertCountEquals(0)
    }
}
