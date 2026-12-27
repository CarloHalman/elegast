package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagsScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    private val opened = mutableListOf<String>()

    private fun show() {
        rule.setScreen { TagsScreen(fake, onBack = { backs++ }, onOpen = { opened += it }) }
        rule.waitForIdle()
    }

    @Test fun theListSaysLoadingBeforeItClaimsThereAreNoTags() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fake.tagsGate = gate
        show()
        rule.onNodeWithText("Loading").assertIsDisplayed()
        rule.onAllNodesWithText("No tags yet. A word you type in the tag step becomes a tag.").assertCountEquals(0)
        gate.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText("No tags yet. A word you type in the tag step becomes a tag.").assertIsDisplayed()
    }

    @Test fun emptyListTellsHowTagsAreMade() {
        show()
        rule.onNodeWithText("No tags yet. A word you type in the tag step becomes a tag.").assertIsDisplayed()
    }

    @Test fun tagsShowTheirAboutAndNoteCount() {
        fake.setTags(testTag("a", "home", about = "Things at home", noteCount = 1), testTag("b", "work", noteCount = 3))
        show()
        rule.onNodeWithText("Things at home, 1 note").assertIsDisplayed()
        rule.onNodeWithText("3 notes").assertIsDisplayed()
        rule.onNodeWithText("work").performClick()
        assertEquals(listOf("b"), opened)
    }

    @Test fun aNewTagIsMade() {
        fake.setTags(testTag("a", "home"))
        show()
        rule.onNodeWithText("New tag").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Add").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("garden")
        rule.waitForIdle()
        rule.onNodeWithText("Add").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("create:garden"), fake.tagCalls)
        rule.onNodeWithText("garden").assertIsDisplayed()
        rule.onNodeWithText("New tag").assertIsDisplayed()
    }

    @Test fun aRefusedLabelShowsWhyAndKeepsTheField() {
        fake.setTags(testTag("a", "home"))
        show()
        rule.onNodeWithText("New tag").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("HOME")
        rule.waitForIdle()
        rule.onNodeWithText("Add").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("\"HOME\" is already a name of the tag \"home\"").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("2")
        rule.waitForIdle()
        rule.onAllNodesWithText("\"HOME\" is already a name of the tag \"home\"").assertCountEquals(0)
    }

    @Test fun oddLabelsAreTakenAsTyped() {
        show()
        val labels = listOf("\"quoted\"", "it's", "50%", "\uD83D\uDE00", "a/b\\c", "<b>x</b>", "tag with spaces")
        for (label in labels) {
            rule.onNodeWithText("New tag").performClick()
            rule.waitForIdle()
            rule.onNode(hasSetTextAction()).performTextInput(label)
            rule.waitForIdle()
            rule.onNodeWithText("Add").performClick()
            rule.waitForIdle()
        }
        assertEquals(labels.map { "create:$it" }, fake.tagCalls)
        rule.onNodeWithText("\uD83D\uDE00").assertIsDisplayed()
    }

    @Test fun aVeryLongLabelStaysInItsRow() {
        val long = "x".repeat(500)
        fake.setTags(testTag("a", long, about = "y".repeat(500)))
        show()
        rule.onNodeWithText("New tag").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

@RunWith(AndroidJUnit4::class)
class TagPageTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0

    private fun show(id: String = "a") {
        rule.setScreen { TagPage(fake, id) { backs++ } }
        rule.waitForIdle()
    }

    private fun field(index: Int) = rule.onAllNodes(hasSetTextAction())[index]

    private fun tags() = fake.setTags(
        testTag("a", "home", about = "At home", noteCount = 2, aliases = listOf("home", "house")),
        testTag("b", "work", noteCount = 1),
    )

    @Test fun aTagThatIsNotThereSaysSo() {
        show("missing")
        rule.onNodeWithText("This tag is not there any more").assertIsDisplayed()
    }

    @Test fun theTagPageSaysLoadingWhileTheTagsLoad() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fake.tagsGate = gate
        tags()
        show()
        rule.onNodeWithText("Loading").assertIsDisplayed()
        rule.onAllNodesWithText("This tag is not there any more").assertCountEquals(0)
        gate.complete(Unit)
        rule.waitForIdle()
        field(0).assertFieldText("home")
    }

    @Test fun showsLabelAboutAndAliases() {
        tags()
        show()
        field(0).assertFieldText("home")
        field(1).assertFieldText("At home")
        rule.onNodeWithText("house").assertIsDisplayed()
        rule.onNodeWithText("Words like these are turned into the main label.").assertIsDisplayed()
    }

    @Test fun leavingWithoutChangesSavesNothing() {
        tags()
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertTrue(fake.tagCalls.isEmpty())
        assertEquals(1, backs)
    }

    @Test fun editedTextIsSavedWhenLeaving() {
        tags()
        show()
        field(0).performTextReplacement("house")
        field(1).performTextReplacement("Where I live")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals(listOf("about:a:Where I live", "rename:a:house"), fake.tagCalls)
        assertEquals(1, backs)
    }

    @Test fun aRefusedRenameKeepsThePageOpen() {
        tags()
        show()
        field(0).performTextReplacement("work")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("\"work\" is already a name of the tag \"work\"").assertIsDisplayed()
        assertEquals(0, backs)
    }

    @Test fun aBlankLabelIsNotSaved() {
        tags()
        show()
        field(0).performTextReplacement("  ")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertTrue(fake.tagCalls.none { it.startsWith("rename") })
        assertEquals(1, backs)
    }

    @Test fun aliasesCanBeAddedAndRemoved() {
        tags()
        show()
        rule.onNodeWithText("Add").assertIsNotEnabled()
        field(2).performTextInput("cottage")
        rule.waitForIdle()
        rule.onNodeWithText("Add").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("cottage").assertIsDisplayed()
        field(2).assertFieldText("")
        rule.onNodeWithContentDescription("Remove alias house").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("house").assertCountEquals(0)
        assertEquals(listOf("alias+:a:cottage", "alias-:a:house"), fake.tagCalls)
    }

    @Test fun takingOffAnAliasAsksFirstAndCancelKeepsIt() {
        tags()
        show()
        rule.onNodeWithContentDescription("Remove alias house").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove the name house?").assertIsDisplayed()
        assertEquals(emptyList<String>(), fake.tagCalls)
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("house").assertIsDisplayed()
        assertEquals(emptyList<String>(), fake.tagCalls)
    }

    @Test fun aRefusedAliasShowsWhy() {
        tags()
        show()
        field(2).performTextInput("work")
        rule.waitForIdle()
        rule.onNodeWithText("Add").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("\"work\" is already a name of the tag \"work\"").assertIsDisplayed()
        field(2).assertFieldText("work")
    }

    @Test fun theTagPageHasNoMergeSection() {
        tags()
        show()
        rule.onAllNodesWithText("Merge another tag into this one", ignoreCase = true).assertCountEquals(0)
        rule.onNodeWithText("Delete tag").performScrollTo().assertIsDisplayed()
    }

    @Test fun deletingAsksFirstAndLeaves() {
        tags()
        show()
        rule.onNodeWithText("Delete tag").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete home?").assertIsDisplayed()
        rule.onNodeWithText("It is taken off 2 notes. The notes and their text stay.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.tagCalls.isEmpty())
        rule.onNodeWithText("Delete tag").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete:a"), fake.tagCalls)
        assertEquals("the page closes once, also though the tag list and the delete both ask", 1, backs)
    }

    @Test fun aTagThatIsGoneClosesThePage() {
        tags()
        show()
        fake.setTags(testTag("b", "work"))
        rule.waitForIdle()
        assertEquals(1, backs)
    }

    @Test fun anUnknownTagClosesThePage() {
        tags()
        show("missing")
        assertEquals(1, backs)
    }

    @Test fun veryLongLabelAboutAndAliasAreKept() {
        val long = "z".repeat(1500)
        tags()
        show()
        field(0).performTextReplacement(long)
        field(1).performTextReplacement(long)
        field(2).performTextInput(long)
        rule.waitForIdle()
        rule.onNodeWithText("Add").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals(listOf("alias+:a:$long", "about:a:$long", "rename:a:$long"), fake.tagCalls)
    }
}
