package nl.elegast.app.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.LibraryScreen
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Starting and ending select mode moves nothing: the search bar and every row keep their place and height. */
@RunWith(AndroidJUnit4::class)
class LibrarySelectShiftTest {
    @get:Rule val rule = createMainThreadComposeRule()
    private val fake = FakeElegast()
    private val titles = listOf("Plain note", "Second note", "Failed note", "A very long title that never fits on one line of a small phone screen at all", "Meeting note", "No language")

    private fun showLibrary(fontScale: Float = 1f, width: Dp = Dp.Unspecified) {
        fake.setNotes(
            testNote("n1", titles[0]),
            testNote("n2", titles[1]),
            testNote("n3", titles[2], status = NoteStatus.FAILED, error = "boom"),
            testNote("n4", titles[3], audioRemoved = true),
            testNote("n5", titles[4], mode = NoteMode.MEETING),
            testNote("n6", titles[5], language = null),
        )
        rule.setScreen {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                Box(if (width.isSpecified) Modifier.width(width) else Modifier) { LibraryScreen(fake, onBack = {}, onOpen = {}, onExport = {}) }
            }
        }
        rule.waitForIdle()
    }

    private fun rows() = titles.map { rule.onNodeWithText(it).getBoundsInRoot() }

    // The unmerged texts: they move when a row gives away width and its title or meta line wraps differently.
    private fun titleTexts() = titles.map { rule.onNodeWithText(it, useUnmergedTree = true).getBoundsInRoot() } + texts()

    // The text column of every row. The fake fonts of the JVM tests are narrow, so a title never wraps; the width of this column still shows a row that gives away room.
    private fun texts() = rule.onAllNodesWithTag("note text", useUnmergedTree = true).let { all -> (0 until all.fetchSemanticsNodes().size).map { all[it].getBoundsInRoot() } }
    private fun chips() = rule.onAllNodesWithTag("language chip", useUnmergedTree = true).let { all -> (0 until all.fetchSemanticsNodes().size).map { all[it].getBoundsInRoot() } }

    private fun assertRowsStill(what: String, rowsBefore: List<DpRect>, titlesBefore: List<DpRect>, chipsBefore: List<DpRect>) {
        rows().forEachIndexed { i, bounds -> assertSameBounds("row $i $what", rowsBefore[i], bounds) }
        titleTexts().forEachIndexed { i, bounds -> assertSameBounds("text $i $what", titlesBefore[i], bounds) }
        val chipsNow = chips()
        assertEquals("language chips $what", chipsBefore.size, chipsNow.size)
        chipsNow.forEachIndexed { i, bounds -> assertSameBounds("language chip $i $what", chipsBefore[i], bounds) }
    }

    private fun search() = rule.onNode(hasSetTextAction()).getBoundsInRoot()
    private fun filter() = rule.onNodeWithContentDescription("Filter notes").getBoundsInRoot()

    @Test fun theSearchBarAndEveryRowStayPutWhenSelectingStartsAndEnds() = checkNothingMoves()

    @Test fun nothingMovesWithLargeFontsOnANarrowScreen() = checkNothingMoves(fontScale = 1.6f, width = 300.dp)

    private fun checkNothingMoves(fontScale: Float = 1f, width: Dp = Dp.Unspecified) {
        showLibrary(fontScale, width)
        val rowsBefore = rows()
        val titlesBefore = titleTexts()
        val chipsBefore = chips()
        val searchBefore = search()
        val filterBefore = filter()

        rule.onNodeWithText(titles[0]).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertExists()
        rule.onNode(hasSetTextAction()).assertExists()
        assertSameBounds("search bar", searchBefore, search())
        assertSameBounds("filter button", filterBefore, filter())
        assertRowsStill("while selecting", rowsBefore, titlesBefore, chipsBefore)

        rule.onNodeWithText(titles[2]).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 selected").assertExists()
        rule.onNodeWithContentDescription("Select all").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("${titles.size} selected").assertExists()
        assertSameBounds("search bar with all selected", searchBefore, search())
        assertRowsStill("with all selected", rowsBefore, titlesBefore, chipsBefore)

        rule.onNodeWithContentDescription("Select none").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Library").assertExists()
        rule.onNodeWithContentDescription("Select none").assertDoesNotExist()
        assertSameBounds("search bar after selecting", searchBefore, search())
        assertRowsStill("after selecting", rowsBefore, titlesBefore, chipsBefore)
    }
}
