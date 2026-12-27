package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.FailureReason
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.After
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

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
        // A request of an earlier test that nobody took must not start a note here.
        TileRequests.take()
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

    @Test fun theChooserListsNoteAndMeetingAndBothCanBePicked() {
        val picked = mutableListOf<NoteMode>()
        rule.setScreen { ModeChooser(anchor = null, modes = chooserModes(NoteMode.QUICK), onPick = { picked += it }, onDismiss = {}) }
        rule.onNodeWithText("Note").assertIsDisplayed()
        rule.onNodeWithText("Meeting").assertIsDisplayed()
        // The rows are tall enough to hit.
        rule.onNodeWithText("Note").assertHeightIsAtLeast(56.dp)
        rule.onNodeWithText("Meeting").assertIsEnabled()
        rule.onNodeWithText("Meeting").performClick()
        rule.onNodeWithText("Note").performClick()
        assertEquals(listOf(NoteMode.MEETING, NoteMode.NOTE), picked)
    }

    @Test fun theChooserDismissesOnATapOutsideTheCardButNotOnARow() {
        var dismissed = 0
        rule.setScreen { ModeChooser(anchor = null, modes = chooserModes(NoteMode.QUICK), onPick = {}, onDismiss = { dismissed++ }) }
        rule.onNodeWithText("Meeting").performClick()
        assertEquals(0, dismissed)
        rule.onRoot().performTouchInput { click(Offset(2f, 2f)) }
        assertEquals(1, dismissed)
    }

    @Test fun theWideWidgetStartsAQuickNoteAndTheArrowOpensTheChooser() {
        val view = render(NoteWidget.views(app, RecordingState.Idle))
        assertEquals("Quick note", view.text(R.id.widget_title).text.toString())
        assertEquals("Tap to start", view.text(R.id.widget_sub).text.toString())
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_sub).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_timer).visibility)
        assertTrue(view.findViewById<View>(R.id.widget_start).hasOnClickListeners())
        assertTrue(view.findViewById<View>(R.id.widget_more).hasOnClickListeners())
    }

    @Test fun theWideWidgetLabelShrinksToFitAndIsHiddenAtTheSmallestWidth() {
        val wide = render(NoteWidget.views(app, RecordingState.Idle, widthDp = 200))
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, wide.text(R.id.widget_title).autoSizeTextType)
        assertEquals(View.VISIBLE, wide.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.VISIBLE, wide.findViewById<View>(R.id.widget_sub).visibility)
        val narrow = render(NoteWidget.views(app, RecordingState.Idle, widthDp = 110))
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.widget_sub).visibility)
        assertEquals("the icon still names what it does", "Quick note", narrow.findViewById<View>(R.id.widget_start).contentDescription.toString())
        val unknown = render(NoteWidget.views(app, RecordingState.Idle))
        assertEquals("without a known width the label stays", View.VISIBLE, unknown.findViewById<View>(R.id.widget_title).visibility)
    }

    @Test fun aRunningNoteKeepsItsTimerAtTheSmallestWidth() {
        val view = render(NoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE), widthDp = 110))
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_timer).visibility)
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

    @Test fun theChooserOffersTheKindsThatAreNotTheDefaultAction() {
        assertEquals(listOf(NoteMode.NOTE, NoteMode.MEETING), chooserModes(NoteMode.QUICK))
        assertEquals(listOf(NoteMode.QUICK, NoteMode.MEETING), chooserModes(NoteMode.NOTE))
    }

    @Test fun theWideWidgetFollowsTheDefaultRecordAction() {
        ElegastSource.override = fake
        try {
            RecordPrefs(app).defaultAction = NoteMode.NOTE
            assertEquals("Note", render(NoteWidget.views(app, RecordingState.Idle)).text(R.id.widget_title).text.toString())
            RecordPrefs(app).defaultAction = NoteMode.QUICK
            assertEquals("Quick note", render(NoteWidget.views(app, RecordingState.Idle)).text(R.id.widget_title).text.toString())
        } finally {
            app.getSharedPreferences("record", 0).edit().clear().commit()
            ElegastSource.override = null
        }
    }

    @Test fun theAppClosesWhenTheNoteOfTheTileIsStopped() {
        ElegastSource.override = fake
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).setup()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            assertTrue(!controller.get().isFinishing)
            fake.stop(withTagStep = false)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(controller.get().isFinishing)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theAppStaysOpenWhenItWasNotOpenedByTheTile() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.QUICK)
            val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(app, MainActivity::class.java)).setup()
            fake.stop(withTagStep = false)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(!controller.get().isFinishing)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theHerbWatermarkHasNoSeeThroughSettingSoItIsOneShade() {
        listOf(NoteWidget.views(app, RecordingState.Idle), NoteWidget.views(app, RecordingState.Recording("n", 0, NoteMode.QUICK)), QuickNoteWidget.views(app, RecordingState.Idle)).forEach {
            assertEquals(1f, render(it).findViewById<View>(R.id.widget_watermark).alpha, 0f)
        }
    }

    @Test fun theTileOpensTheAppOnTheRecordScreenWithARequestToStartAQuickNote() {
        val intent = tileLaunch(app, RecordingState.Idle)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        // The intent carries nothing: the launcher screen is open to every app, so the request goes inside the process.
        assertNull(intent.extras)
        assertEquals(TileRequest(shownRecording = false), TileRequests.take())
        tileLaunch(app, RecordingState.Starting)
        assertEquals(TileRequest(shownRecording = true), TileRequests.take())
        assertNull(TileRequests.take())
    }

    /** The extras the tile used to put in its intent, as another app could send them. */
    private fun foreignRequest(shownRecording: Boolean) = Intent(app, MainActivity::class.java)
        .putExtra("nl.elegast.app.extra.RECORD_MODE", NoteMode.QUICK.id)
        .putExtra("nl.elegast.app.extra.SHOWN_RECORDING", shownRecording)
        .putExtra("nl.elegast.app.extra.FROM_TILE", true)

    @Test fun anIntentFromAnotherAppCannotStartANote() {
        ElegastSource.override = fake
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java, foreignRequest(false)).setup()
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            controller.newIntent(foreignRequest(false))
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            assertEquals(emptyList<Boolean>(), fake.stopCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun anIntentFromAnotherAppCannotStopANote() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.QUICK)
            val controller = Robolectric.buildActivity(MainActivity::class.java, foreignRequest(true)).setup()
            controller.newIntent(foreignRequest(true))
            assertEquals(emptyList<Boolean>(), fake.stopCalls)
            assertTrue(fake.recordingState.value is RecordingState.Recording)
            // The screen does not close the app when this note ends either: it was not the tile that asked.
            fake.stop(withTagStep = false)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(!controller.get().isFinishing)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun extrasThatAreMalformedDoNotCrashTheScreen() {
        ElegastSource.override = fake
        try {
            val broken = Intent(app, MainActivity::class.java)
                .putExtra("nl.elegast.app.extra.RECORD_MODE", intArrayOf(1, 2))
                .putExtra("nl.elegast.app.extra.SHOWN_RECORDING", "yes")
                .putExtra("nl.elegast.app.extra.FROM_TILE", android.os.Bundle())
            val controller = Robolectric.buildActivity(MainActivity::class.java, broken).setup()
            controller.newIntent(broken)
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theTileRequestReachesTheScreenThatIsAlreadyOpen() {
        ElegastSource.override = fake
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            controller.newIntent(tileLaunch(app, RecordingState.Idle))
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            // It was taken, so a later start of the screen does not start a second note.
            assertNull(TileRequests.take())
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun aTileRequestThatNobodyTookIsDroppedWhenItIsOld() {
        ElegastSource.override = fake
        var now = 1_000_000L
        AppClock.elapsedSource = { now }
        try {
            val intent = tileLaunch(app, RecordingState.Idle)
            now += TileRequests.MAX_AGE_MS + 1
            Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            // One that is still fresh is taken.
            tileLaunch(app, RecordingState.Idle)
            now += TileRequests.MAX_AGE_MS
            Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        } finally {
            AppClock.elapsedSource = SystemClock::elapsedRealtime
            ElegastSource.override = null
        }
    }

    @Test fun theAgeOfATileRequestIgnoresChangesOfTheClockOfThePhone() {
        var wall = 5_000_000L
        var elapsed = 1_000L
        AppClock.source = { wall }
        AppClock.elapsedSource = { elapsed }
        try {
            // The clock is set back after the tap: the request is still dropped once the time since the tap passes the limit.
            TileRequests.post(TileRequest(shownRecording = false))
            wall -= 10 * 60_000L
            elapsed += TileRequests.MAX_AGE_MS + 1
            assertNull(TileRequests.take())
            // The clock is set forward: a request that is still fresh is kept.
            TileRequests.post(TileRequest(shownRecording = false))
            wall += 10 * 60_000L
            elapsed += TileRequests.MAX_AGE_MS
            assertEquals(TileRequest(shownRecording = false), TileRequests.take())
        } finally {
            AppClock.source = System::currentTimeMillis
            AppClock.elapsedSource = SystemClock::elapsedRealtime
        }
    }

    @Test fun aLauncherStartRightAfterAnUntakenTileTapStartsNoNote() {
        ElegastSource.override = fake
        try {
            tileLaunch(app, RecordingState.Idle)
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(app, MainActivity::class.java)
            Robolectric.buildActivity(MainActivity::class.java, launcher).setup()
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            // The request is gone, so the tile's own start that comes too late takes nothing either.
            assertNull(TileRequests.take())
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun aScreenMadeAgainFromItsSavedStateTakesNoOlderTileRequest() {
        ElegastSource.override = fake
        val now = 1_000_000L
        AppClock.elapsedSource = { now }
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).setup()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            // Made again with the tile's intent and no new tap: nothing starts.
            controller.recreate()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            // A request from before the screen was made again is not taken by it either.
            tileLaunch(app, RecordingState.Idle)
            controller.recreate()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            // Any start other than the tile's own then drops it.
            controller.newIntent(Intent(Intent.ACTION_MAIN).setClass(app, MainActivity::class.java))
            assertNull(TileRequests.take())
        } finally {
            AppClock.elapsedSource = SystemClock::elapsedRealtime
            ElegastSource.override = null
        }
    }

    /** The saved state of a screen that Android ended with its process; the clock then moves on a minute. */
    private fun stateOfAnEndedScreen(): Bundle {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(app, MainActivity::class.java)
        val first = Robolectric.buildActivity(MainActivity::class.java, launcher).setup()
        val state = Bundle()
        first.saveInstanceState(state)
        first.pause().stop().destroy()
        val savedAt = AppClock.elapsed()
        AppClock.elapsedSource = { savedAt + 60_000L }
        return state
    }

    @Test fun aTileTapAfterAndroidEndedTheAppStartsANote() {
        ElegastSource.override = fake
        AppClock.elapsedSource = { 1_000_000L }
        try {
            val state = stateOfAnEndedScreen()
            val tile = tileLaunch(app, RecordingState.Idle)
            // The screen comes back with the intent it was first opened with, then the tile's start arrives.
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(app, MainActivity::class.java)
            val controller = Robolectric.buildActivity(MainActivity::class.java, launcher).setup(state)
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            controller.newIntent(tile)
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        } finally {
            AppClock.elapsedSource = SystemClock::elapsedRealtime
            ElegastSource.override = null
        }
    }

    @Test fun aTileTapThatBringsBackTheEndedScreenWithItsIntentStartsANote() {
        ElegastSource.override = fake
        AppClock.elapsedSource = { 1_000_000L }
        try {
            val state = stateOfAnEndedScreen()
            Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).setup(state)
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
            assertNull(TileRequests.take())
        } finally {
            AppClock.elapsedSource = SystemClock::elapsedRealtime
            ElegastSource.override = null
        }
    }

    @Test fun theTileRequestWaitsOnlyAFewSeconds() {
        assertTrue(TileRequests.MAX_AGE_MS <= 3_000L)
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

    @Test fun theAppStartsAQuickNoteAtOnceWhenTheTileAsksForOne() {
        ElegastSource.override = fake
        try {
            Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).create().get()
            assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theAppStopsTheRunningNoteWhenTheTileAsksWhileANoteWithTagsRuns() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.NOTE)
            Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, fake.recordingState.value)).create().get()
            assertEquals(listOf(true), fake.stopCalls)
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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

    private val failure = nl.elegast.core.TagSaveFailure("note-1", "work", emptyList(), "database or disk is full", FailureReason.NO_SPACE)

    @Test fun theFailureCardShowsOverTheDimmedScreenWithRetryAndDismiss() {
        fake.setTagSaveFailure(failure)
        rule.setScreen { TagSaveFailureScreen(fake) }
        rule.waitForIdle()
        rule.onNodeWithText("Tags not saved").assertIsDisplayed()
        rule.onNodeWithText("Reason: Not enough free storage").assertIsDisplayed()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, fake.retryTagSaveCalls)
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.dismissTagSaveFailureCalls)
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }
}

/** The transparent screen of the widgets while a tag save fails. */
@RunWith(AndroidJUnit4::class)
class QuickNoteFailureTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val fake = FakeElegast()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val failure = nl.elegast.core.TagSaveFailure("note-1", "work", emptyList(), "database or disk is full", FailureReason.NO_SPACE)

    @Before fun setUp() {
        grantRecordPermissions()
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = "", mode = NoteMode.NOTE))
        ElegastSource.override = fake
        TileRequests.take()
    }

    @After fun tearDown() {
        ElegastSource.override = null
    }

    private fun open(mode: NoteMode): QuickNoteActivity {
        var opened: QuickNoteActivity? = null
        ActivityScenario.launch<QuickNoteActivity>(
            Intent(app, QuickNoteActivity::class.java).putExtra(QuickNoteActivity.EXTRA_MODE, mode.id),
        ).onActivity { opened = it }
        return opened!!
    }

    @Test fun theWidgetScreenStaysOpenForATagSaveThatFailsAndClosesOnDismiss() {
        fake.start(NoteMode.NOTE)
        val activity = open(NoteMode.NOTE)
        rule.waitForIdle()
        // The tap stopped the running note and its tag card is open. Then the save fails and the step closes.
        assertEquals(listOf(true), fake.stopCalls)
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        fake.setTagSaveFailure(failure)
        fake.setPrompt(null)
        rule.waitForIdle()
        assertTrue(!activity.isFinishing)
        rule.onNodeWithText("Tags not saved").assertIsDisplayed()
        rule.onNodeWithText("Reason: Not enough free storage").assertIsDisplayed()
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(1, fake.dismissTagSaveFailureCalls)
        rule.waitUntil(5_000) { activity.isFinishing }
    }

    @Test fun aFailureFromBeforeDoesNotHoldTheWidgetScreenOpen() {
        fake.setTagSaveFailure(failure)
        fake.start(NoteMode.QUICK)
        val activity = open(NoteMode.QUICK)
        rule.waitUntil(5_000) { activity.isFinishing }
        rule.onAllNodesWithText("Tags not saved").assertCountEquals(0)
    }
}
