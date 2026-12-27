package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class LibraryScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    private val opened = mutableListOf<String>()
    private val exported = mutableListOf<List<String>?>()

    private val plumber = testNote("n1", "Call the plumber", text = "Call the plumber about the leak", tags = listOf("home"), createdAtMillis = 1_700_000_300_000L)
    private val meeting = testNote("n2", "Budget review", text = "The budget is fine", mode = NoteMode.MEETING, language = "nl", tags = listOf("work"), createdAtMillis = 1_700_000_200_000L)
    private val failed = testNote("n3", "Broken note", NoteStatus.FAILED, text = "", error = "The model is missing", createdAtMillis = 1_700_000_100_000L)

    private fun show() {
        rule.setScreen {
            LibraryScreen(fake, onBack = { backs++ }, onOpen = { opened += it }, onExport = { exported += it })
        }
        rule.waitForIdle()
    }

    private fun search(text: String) {
        rule.onNode(hasSetTextAction()).performTextInput(text)
        rule.waitForIdle()
    }

    @Test fun emptyLibraryTellsThereAreNoNotes() {
        show()
        rule.onNodeWithText("No notes yet.").assertIsDisplayed()
    }

    @Test fun notesAreListedWithTheirFacts() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").assertIsDisplayed()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        rule.onNodeWithText("home").assertIsDisplayed()
        rule.onNodeWithText("NL").assertIsDisplayed()
        rule.onNodeWithText("Meeting").assertIsDisplayed()
        rule.onAllNodesWithText("00:12").assertCountEquals(2)
    }

    @Test fun noteStatesGetTheirLabels() {
        fake.setNotes(
            testNote("a", "", NoteStatus.DONE, text = ""),
            testNote("b", "", NoteStatus.PENDING, text = ""),
            testNote("c", "Audio gone", audioRemoved = true),
            testNote("d", "", NoteStatus.RECORDING, text = ""),
        )
        show()
        rule.onNodeWithText("(no speech)").assertIsDisplayed()
        rule.onNodeWithText("(not transcribed yet)").assertIsDisplayed()
        rule.onNodeWithText("(recording)").assertIsDisplayed()
        rule.onNodeWithText("waiting to be transcribed").assertIsDisplayed()
        rule.onNodeWithText("audio deleted").assertIsDisplayed()
    }

    @Test fun failedNoteShowsItsErrorAndCanBeRetried() {
        fake.setNotes(failed)
        show()
        rule.onNodeWithText("Something went wrong").assertIsDisplayed()
        rule.onNodeWithText("failed").assertIsDisplayed()
        rule.onNodeWithContentDescription("Retry").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        rule.onAllNodesWithText("Retry").assertCountEquals(0)
        assertEquals(listOf("n3"), fake.retried)
    }

    @Test fun tappingANoteOpensIt() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Budget review").performClick()
        assertEquals(listOf("n2"), opened)
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun searchPassesTheQueryAndNarrowsTheList() {
        fake.setNotes(plumber, meeting)
        show()
        search("plumber")
        assertEquals("plumber", fake.noteQueries.last().first)
        rule.onNodeWithText("Call the plumber").assertIsDisplayed()
        rule.onAllNodesWithText("Budget review").assertCountEquals(0)
    }

    @Test fun searchWithoutAMatchSaysSo() {
        fake.setNotes(plumber)
        show()
        search("zebra")
        rule.onNodeWithText("No notes match.").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.waitForIdle()
        rule.onNodeWithText("Call the plumber").assertIsDisplayed()
        assertEquals("", fake.noteQueries.last().first)
    }

    @Test fun searchTakesQuotesSymbolsAndEmojiAsPlainText() {
        val emoji = testNote("e", "Idea", text = "Great idea \uD83D\uDE00 with \"quotes\" and 100% of it")
        fake.setNotes(plumber, emoji)
        show()
        val queries = listOf("\"quotes\"", "'", "\"", "100%", "_", "\\", "*", "a\" OR \"b", "(", "[", "%00", "\uD83D\uDE00", "\uD83C\uDF99\uFE0F", "<b>x</b>", "'; DROP TABLE notes; --", "\u202Eabc")
        for (q in queries) {
            search(q)
            assertEquals("the query reaches the core as typed", q, fake.noteQueries.last().first)
            rule.onNode(hasSetTextAction()).performTextClearance()
            rule.waitForIdle()
        }
        search("\"quotes\"")
        rule.onNodeWithText("Idea").assertIsDisplayed()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
        rule.onNode(hasSetTextAction()).performTextClearance()
        search("\uD83D\uDE00")
        rule.onNodeWithText("Idea").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextClearance()
        search("\uD83C\uDF99\uFE0F")
        rule.onNodeWithText("No notes match.").assertIsDisplayed()
    }

    @Test fun veryLongSearchTextIsKept() {
        fake.setNotes(plumber)
        show()
        val long = "word ".repeat(2000)
        search(long)
        assertEquals(long, fake.noteQueries.last().first)
        rule.onNodeWithText("No notes match.").assertIsDisplayed()
    }

    private fun openFilter() {
        rule.onNodeWithContentDescription("Filter notes").performClick()
        rule.waitForIdle()
    }

    @Test fun modeFilterNarrowsTheListAndShowsABadge() {
        fake.setNotes(plumber, meeting)
        fake.setTags(testTag("t1", "home"), testTag("t2", "work"))
        show()
        openFilter()
        rule.menuItem("Mode").performClick()
        rule.waitForIdle()
        rule.menuItem("Meeting").assertIsDisplayed()
        rule.menuItem("Meeting").performClick()
        rule.waitForIdle()
        assertEquals(setOf(NoteMode.MEETING), fake.noteQueries.last().second.modes)
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        rule.onNodeWithText("1").assertIsDisplayed()
    }

    @Test fun tagAndLanguageFiltersCombine() {
        fake.setNotes(plumber, meeting)
        fake.setTags(testTag("t1", "home"), testTag("t2", "work"))
        show()
        openFilter()
        rule.menuItem("Tags").performClick()
        rule.waitForIdle()
        rule.menuItem("work").performClick()
        rule.waitForIdle()
        assertEquals(setOf("t2"), fake.noteQueries.last().second.tagIds)
        // A tag stays ticked, the menu stays on its page, so a second tag can be added.
        rule.menuItem("home").performClick()
        rule.waitForIdle()
        assertEquals(setOf("t1", "t2"), fake.noteQueries.last().second.tagIds)
        rule.menuItem("Filter").performClick()
        rule.waitForIdle()
        rule.menuItem("Language").performClick()
        rule.waitForIdle()
        rule.menuItem("Nederlands").performClick()
        rule.waitForIdle()
        assertEquals(setOf("nl"), fake.noteQueries.last().second.languages)
        rule.onNodeWithText("2").assertIsDisplayed()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
    }

    @Test fun clearFiltersRestoresTheList() {
        fake.setNotes(plumber, meeting)
        show()
        openFilter()
        rule.menuItem("Mode").performClick()
        rule.waitForIdle()
        rule.menuItem("Quick").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Budget review").assertCountEquals(0)
        openFilter()
        rule.menuItem("Clear filters").performClick()
        rule.waitForIdle()
        assertEquals(emptySet<NoteMode>(), fake.noteQueries.last().second.modes)
        rule.onNodeWithText("Budget review").assertIsDisplayed()
    }

    @Test fun filterWithoutMatchSaysSoAndNoTagsYetIsShown() {
        fake.setNotes(plumber)
        show()
        openFilter()
        rule.menuItem("Tags").performClick()
        rule.waitForIdle()
        rule.menuItem("No tags yet").assertIsDisplayed()
        rule.menuItem("Filter").performClick()
        rule.waitForIdle()
        rule.menuItem("Mode").performClick()
        rule.waitForIdle()
        rule.menuItem("Meeting").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No notes match.").assertIsDisplayed()
    }

    @Test fun dateDialogOpensAndCancels() {
        fake.setNotes(plumber)
        show()
        openFilter()
        rule.menuItem("Date").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Date range").assertIsDisplayed()
        rule.onNodeWithText("Start date").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Date range").assertCountEquals(0)
        assertTrue(fake.noteQueries.last().second.fromDate == null)
    }

    @Test fun theDatesTypedInTheRangeDialogSurviveATurnOfThePhone() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        restoration.setContent {
            nl.elegast.app.ui.ElegastTheme(nl.elegast.app.ui.Appearance()) {
                DateRangeDialog(from = java.time.LocalDate.of(2026, 3, 5), to = null, onApply = { _, _ -> }, onDismiss = {})
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("Any").assertCountEquals(1)
        rule.dialogButton("Clear").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Any").assertCountEquals(2)
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onAllNodesWithText("Any").assertCountEquals(2)
    }

    @Test fun theExportButtonOpensAMassExport() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithContentDescription("Export notes").performClick()
        assertEquals(listOf<List<String>?>(null), exported)
    }

    @Test fun longPressSelectsAndExportsAndDeletes() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithText("Budget review").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        assertTrue("a tap while selecting does not open the note", opened.isEmpty())
        rule.onNodeWithContentDescription("Export selected notes").performClick()
        assertEquals(listOf(listOf("n1", "n2")), exported)
        rule.onNodeWithContentDescription("Delete selected notes").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete 2 notes?").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(listOf("n1", "n2")), fake.deleted)
        rule.onNodeWithText("No notes yet.").assertIsDisplayed()
    }

    @Test fun selectAllTicksEveryShownNoteAndTurnsIntoSelectNone() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithContentDescription("Select all").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        rule.onNodeWithContentDescription("Select none").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Library").assertIsDisplayed()
    }

    // Native graphics, so the text has the height of a real font: with the plain test text a line is 36 dp tall.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theLanguageIsASmallChipSoRowsAreAsHighWithOrWithoutIt() {
        val withLanguage = testNote("a", "First", createdAtMillis = 1_700_000_300_000L)
        val without = testNote("b", "Second", language = null, createdAtMillis = 1_700_000_200_000L)
        val withLanguageAgain = testNote("c", "Third", createdAtMillis = 1_700_000_100_000L)
        fake.setNotes(withLanguage, without, withLanguageAgain)
        show()
        rule.onAllNodesWithTag("language chip", useUnmergedTree = true).assertCountEquals(2)
        rule.onAllNodesWithTag("language chip", useUnmergedTree = true)[0].assertHeightIsEqualTo(16.dp)
        val first = rule.onNodeWithText("First", useUnmergedTree = true).getBoundsInRoot().top
        val second = rule.onNodeWithText("Second", useUnmergedTree = true).getBoundsInRoot().top
        val third = rule.onNodeWithText("Third", useUnmergedTree = true).getBoundsInRoot().top
        assertEquals("a row with a label is as high as one without", (second - first).value, (third - second).value, 0.6f)
    }

    @Test fun whilePickingNotesEachRowSaysIfItIsPicked() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onAllNodes(androidx.compose.ui.test.isSelected()).assertCountEquals(0)
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Call the plumber").assertIsSelected()
        rule.onNodeWithText("Budget review").assertIsNotSelected()
    }

    @Test fun theCheckMarkOfASelectedNoteIsOnTheRight() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        val check = rule.onNodeWithContentDescription("Selected", useUnmergedTree = true).getBoundsInRoot()
        val title = rule.onNodeWithText("Call the plumber", useUnmergedTree = true).getBoundsInRoot()
        val screen = rule.onRoot().getBoundsInRoot()
        assertTrue("the check mark is right of the title", check.left > title.right)
        assertTrue("the check mark is at the right edge", screen.right - check.right < 40.dp)
        assertTrue("the title keeps its place at the left", title.left < 24.dp)
    }

    @Test fun deleteCanBeCancelledAndSelectionCanBeDropped() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Delete selected notes").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete this note?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.deleted.isEmpty())
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Library").assertIsDisplayed()
        assertEquals("the back arrow only drops the selection", 0, backs)
    }

    @Test fun aSelectedNoteThatIsFilteredAwayLeavesTheSelection() {
        fake.setNotes(plumber, meeting)
        show()
        rule.onNodeWithText("Call the plumber").performTouchInput { longClick() }
        rule.waitForIdle()
        search("budget")
        rule.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test fun aNoteDeletedElsewhereLeavesTheList() {
        fake.setNotes(plumber, meeting)
        show()
        fake.delete(listOf("n1"))
        rule.waitForIdle()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
        rule.onNodeWithText("Budget review").assertIsDisplayed()
    }

    @Test fun theDayLabelsFollowTheAppClock() {
        val noted = 1_700_000_000_000L
        fake.setNotes(testNote("n1", "Call the plumber", createdAtMillis = noted))
        // Ten minutes later is the same day in UTC and in the zone of the machine.
        val sameDay = noted + 10 * 60_000L
        AppClock.source = { sameDay }
        try {
            rule.setContent { nl.elegast.app.ui.ElegastTheme(nl.elegast.app.ui.Appearance()) { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) } }
            rule.waitForIdle()
            rule.onNodeWithText("Today", substring = true).assertIsDisplayed()
        } finally {
            AppClock.source = System::currentTimeMillis
        }
    }
}
