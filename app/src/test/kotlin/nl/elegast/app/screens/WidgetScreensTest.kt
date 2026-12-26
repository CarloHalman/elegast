package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric

/** The tag card over the home screen, the mode chooser, and the two widgets as the launcher draws them. */
@RunWith(AndroidJUnit4::class)
class WidgetScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fake = FakeElegast()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        grantRecordPermissions()
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = "", mode = NoteMode.NOTE))
        fake.setTags(testTag("a", "home", noteCount = 2), testTag("b", "work", noteCount = 1))
        app.getSharedPreferences("widget", 0).edit().clear().commit()
    }

    private fun showCard() {
        fake.setPrompt("note-1")
        rule.setScreen { TagCardScreen(fake, "note-1") }
        rule.waitForIdle()
    }

    /** The widget as the launcher builds it, as a view tree. */
    private fun render(views: android.widget.RemoteViews): View = views.apply(app, FrameLayout(app))

    private fun View.text(id: Int): TextView = findViewById(id)

    @Test fun theCardShowsItsPartsAndTheTagsAsChips() {
        showCard()
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Closes in 5 s").assertIsDisplayed()
        rule.onNodeWithText("Type or speak tags").assertIsDisplayed()
        rule.onNodeWithText("home").assertIsDisplayed()
        rule.onNodeWithText("work").assertIsDisplayed()
        rule.onNodeWithText("OK").assertIsDisplayed()
    }

    @Test fun withoutTagsTheCardSaysWordsBecomeTags() {
        fake.setTags()
        showCard()
        rule.onNodeWithText("No tags yet. A word you type here becomes a tag.").assertIsDisplayed()
    }

    @Test fun typedWordsAndTickedTagsAreSavedOnOk() {
        showCard()
        rule.onNode(hasSetTextAction()).performTextInput("plumber")
        rule.onNodeWithText("work").performClick()
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "plumber", listOf("b"))), fake.finishTaggingCalls)
        assertNull(fake.tagPrompt.value)
    }

    @Test fun aTouchedCardStopsCountingAndWaitsForOk() {
        showCard()
        rule.onNode(hasSetTextAction()).performTextInput("idea")
        rule.passTime(20_000)
        rule.settle()
        rule.waitForIdle()
        assertTrue(fake.finishTaggingCalls.isEmpty())
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple("note-1", "idea", emptyList<String>())), fake.finishTaggingCalls)
    }

    @Test fun anUntouchedCardClosesByItself() {
        showCard()
        rule.passTime(5_600)
        rule.settle()
        rule.waitForIdle()
        assertEquals(1, fake.finishTaggingCalls.size)
    }

    @Test fun backSavesTheCard() {
        showCard()
        rule.onNode(hasSetTextAction()).performTextInput("later")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, fake.finishTaggingCalls.size)
    }

    @Test fun theChooserListsNoteAndMeetingWithMeetingNotAvailable() {
        val picked = mutableListOf<NoteMode>()
        rule.setScreen { ModeChooser(NoteMode.NOTE, anchor = null, onPick = { picked += it }, onDismiss = {}) }
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Meeting").assertIsDisplayed()
        rule.onNodeWithText("Not available yet").assertIsDisplayed()
        rule.onNodeWithText("Meeting").performClick()
        assertTrue(picked.isEmpty())
        rule.onNodeWithText("Note").performClick()
        assertEquals(listOf(NoteMode.NOTE), picked)
    }

    @Test fun theChooserDismissesOnATapOutsideTheCardButNotOnTheDisabledRow() {
        var dismissed = 0
        rule.setScreen { ModeChooser(NoteMode.NOTE, anchor = null, onPick = {}, onDismiss = { dismissed++ }) }
        rule.onNodeWithText("Meeting").performClick()
        assertEquals(0, dismissed)
        rule.onRoot().performTouchInput { click(Offset(2f, 2f)) }
        assertEquals(1, dismissed)
    }

    @Test fun theWideWidgetStartsTheModeLastPickedAndTheArrowOpensTheChooser() {
        val view = render(NoteWidget.views(app, RecordingState.Idle))
        assertEquals("Note", view.text(R.id.widget_title).text.toString())
        assertEquals("Tap to start", view.text(R.id.widget_sub).text.toString())
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_sub).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_timer).visibility)
        assertTrue(view.findViewById<View>(R.id.widget_start).hasOnClickListeners())
        assertTrue(view.findViewById<View>(R.id.widget_more).hasOnClickListeners())
    }

    @Test fun aRunningNoteTurnsTheWideWidgetIntoAStopWithATimerAndNoChooser() {
        val view = render(NoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE)))
        assertEquals("Stop", view.text(R.id.widget_title).text.toString())
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_sub).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_timer).visibility)
        assertTrue(view.findViewById<View>(R.id.widget_start).hasOnClickListeners())
        assertTrue(!view.findViewById<View>(R.id.widget_more).hasOnClickListeners())
    }

    @Test fun theSmallWidgetShowsItsLabelThenTheTimerOfAQuickNote() {
        val idle = render(QuickNoteWidget.views(app, RecordingState.Idle))
        assertEquals("Quick note", idle.text(R.id.widget_label).text.toString())
        assertEquals(View.GONE, idle.findViewById<View>(R.id.widget_timer).visibility)
        assertTrue(idle.findViewById<View>(R.id.widget_root).hasOnClickListeners())
        val running = render(QuickNoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis(), NoteMode.QUICK)))
        assertEquals(View.GONE, running.findViewById<View>(R.id.widget_label).visibility)
        assertEquals(View.VISIBLE, running.findViewById<View>(R.id.widget_timer).visibility)
        val starting = render(QuickNoteWidget.views(app, RecordingState.Starting))
        assertEquals("Starting", starting.text(R.id.widget_label).text.toString())
    }

    @Test fun theChooserOnlyStoresPickableModes() {
        assertEquals(NoteMode.NOTE, WidgetMode.get(app))
        WidgetMode.set(app, NoteMode.MEETING)
        assertEquals(NoteMode.NOTE, WidgetMode.get(app))
        app.getSharedPreferences("widget", 0).edit().putString("mode", "meeting").commit()
        assertEquals(NoteMode.NOTE, WidgetMode.get(app))
    }

    @Test fun theNoteWidgetTapStartsANoteThroughTheTransparentScreen() {
        ElegastSource.override = fake
        try {
            val intent = Intent(app, QuickNoteActivity::class.java).putExtra(QuickNoteActivity.EXTRA_MODE, NoteMode.NOTE.id)
            Robolectric.buildActivity(QuickNoteActivity::class.java, intent).create().get()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theSmallWidgetTapStartsAQuickNote() {
        ElegastSource.override = fake
        try {
            val intent = Intent(app, QuickNoteActivity::class.java)
            Robolectric.buildActivity(QuickNoteActivity::class.java, intent).create().get()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theTileStopsAQuickNoteItselfAndOpensTheScreenForTheRest() {
        assertEquals(TileTap.OPEN_SCREEN, tileTap(RecordingState.Idle))
        assertEquals(TileTap.OPEN_SCREEN, tileTap(RecordingState.Starting))
        assertEquals(TileTap.STOP_HERE, tileTap(RecordingState.Recording("n", 0, NoteMode.QUICK)))
        assertEquals(TileTap.OPEN_SCREEN, tileTap(RecordingState.Recording("n", 0, NoteMode.NOTE)))
    }
}
