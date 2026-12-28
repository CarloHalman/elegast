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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The mode chooser, the two widgets as the launcher draws them, and the tile. */
@RunWith(AndroidJUnit4::class)
class WidgetScreensTest {
    @get:Rule val rule = createMainThreadAndroidComposeRule<ComponentActivity>()
    private val fake = FakeElegast()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        grantRecordPermissions()
        fake.setNotes(testNote("note-1", "", NoteStatus.PENDING, text = "", mode = NoteMode.NOTE))
        app.getSharedPreferences("widget", 0).edit().clear().commit()
        // A request of an earlier test that nobody took must not start a note here.
        TileRequests.take()
    }

    @After fun tearDown() = resetAppGlobals()

    /** The widget as the launcher builds it, as a view tree. */
    private fun render(views: android.widget.RemoteViews): View = views.apply(app, FrameLayout(app))

    private fun View.text(id: Int): TextView = findViewById(id)

    private fun View.imageRes(id: Int): Int = shadowOf(findViewById<android.widget.ImageView>(id).drawable).createdFromResId

    @Test fun theChooserListsNoteAndMeetingAndBothCanBePicked() {
        val picked = mutableListOf<NoteMode>()
        rule.setScreen { ModeChooser(anchor = null, modes = chooserModes(), onPick = { picked += it }, onDismiss = {}) }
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
        rule.setScreen { ModeChooser(anchor = null, modes = chooserModes(), onPick = {}, onDismiss = { dismissed++ }) }
        rule.onNodeWithText("Meeting").performClick()
        assertEquals(0, dismissed)
        rule.onRoot().performTouchInput { click(Offset(2f, 2f)) }
        assertEquals(1, dismissed)
    }

    @Test fun theWideWidgetStartsANoteAndTheArrowOpensTheChooser() {
        val view = render(NoteWidget.views(app, RecordingState.Idle))
        assertEquals("Note", view.text(R.id.widget_title).text.toString())
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_timer).visibility)
        assertEquals(R.drawable.ic_widget_herb, view.imageRes(R.id.widget_icon))
        assertTrue(view.findViewById<View>(R.id.widget_start).hasOnClickListeners())
        assertTrue(view.findViewById<View>(R.id.widget_more).hasOnClickListeners())
        // Nothing runs while idle: the outline is hidden and the pill is whole.
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_pulse).visibility)
        assertEquals(R.drawable.widget_note_bg, shadowOf(view.findViewById<View>(R.id.widget_root).background).createdFromResId)
    }

    @Test fun theWideWidgetLabelShrinksToFitAndIsHiddenAtTheSmallestWidth() {
        val wide = render(NoteWidget.views(app, RecordingState.Idle, widthDp = 200))
        assertEquals(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, wide.text(R.id.widget_title).autoSizeTextType)
        assertEquals(View.VISIBLE, wide.findViewById<View>(R.id.widget_title).visibility)
        val narrow = render(NoteWidget.views(app, RecordingState.Idle, widthDp = 110))
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.widget_title).visibility)
        assertEquals("the icon still names what it does", "Note", narrow.findViewById<View>(R.id.widget_start).contentDescription.toString())
        val unknown = render(NoteWidget.views(app, RecordingState.Idle))
        assertEquals("without a known width the label stays", View.VISIBLE, unknown.findViewById<View>(R.id.widget_title).visibility)
    }

    @Test fun aRunningNoteKeepsItsTimerAtTheSmallestWidth() {
        val view = render(NoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE), widthDp = 110))
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_timer).visibility)
    }

    @Test fun theNarrowestWideWidgetHasTheBigHerbFurtherLeft() {
        fun background(state: RecordingState, width: Int) =
            shadowOf(render(NoteWidget.views(app, state, widthDp = width)).findViewById<View>(R.id.widget_root).background).createdFromResId
        val recording = RecordingState.Recording("n", System.currentTimeMillis(), NoteMode.NOTE)
        assertEquals(R.drawable.widget_note_bg_narrow, background(RecordingState.Idle, 110))
        assertEquals(R.drawable.widget_note_bg, background(RecordingState.Idle, 170))
        assertEquals(R.drawable.widget_note_bg_narrow_rec, background(recording, 110))
        assertEquals(R.drawable.widget_note_bg_rec, background(recording, 200))
    }

    @Test fun aRunningNoteTurnsTheWideWidgetIntoAStopWithATimerAndNoChooser() {
        val view = render(NoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis() - 12_000, NoteMode.NOTE)))
        // The time takes the place of the label, and the microphone of the herb is a stop square.
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_timer).visibility)
        assertEquals(R.drawable.ic_widget_herb_rec, view.imageRes(R.id.widget_icon))
        assertEquals("Stop", view.findViewById<View>(R.id.widget_start).contentDescription.toString())
        assertTrue(view.findViewById<View>(R.id.widget_start).hasOnClickListeners())
        assertTrue(!view.findViewById<View>(R.id.widget_more).hasOnClickListeners())
        assertFadesTwoSeconds(view.findViewById(R.id.widget_pulse))
        // The pill stops at the inner edge of the outline, so nothing of it shows outside the outline.
        assertEquals(R.drawable.widget_note_bg_rec, shadowOf(view.findViewById<View>(R.id.widget_root).background).createdFromResId)
    }

    /** The outline fades by the frames of its drawable, which the indeterminate bar starts: the widget needs no updates for it. */
    private fun assertFadesTwoSeconds(pulse: android.widget.ProgressBar) {
        assertEquals(View.VISIBLE, pulse.visibility)
        val frames = pulse.indeterminateDrawable as android.graphics.drawable.AnimationDrawable
        assertTrue(!frames.isOneShot)
        assertEquals(2_000, (0 until frames.numberOfFrames).sumOf { frames.getDuration(it) })
    }

    @Test fun theSmallWidgetShowsItsLabelThenTheTimerOfANote() {
        val idle = render(QuickNoteWidget.views(app, RecordingState.Idle))
        assertEquals("Note", idle.text(R.id.widget_label).text.toString())
        assertEquals(View.GONE, idle.findViewById<View>(R.id.widget_timer).visibility)
        assertTrue(idle.findViewById<View>(R.id.widget_root).hasOnClickListeners())
        val running = render(QuickNoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis(), NoteMode.NOTE)))
        assertEquals(View.GONE, running.findViewById<View>(R.id.widget_label).visibility)
        assertEquals(View.VISIBLE, running.findViewById<View>(R.id.widget_timer).visibility)
        val starting = render(QuickNoteWidget.views(app, RecordingState.Starting))
        assertEquals("Starting", starting.text(R.id.widget_label).text.toString())
    }

    @Test fun theChooserOffersNoteAndMeeting() {
        assertEquals(listOf(NoteMode.NOTE, NoteMode.MEETING), chooserModes())
    }

    @Test fun theAppClosesWhenTheNoteOfTheTileIsStopped() {
        ElegastSource.override = fake
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).setup()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
            assertTrue(!controller.get().isFinishing)
            fake.stop()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(controller.get().isFinishing)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theAppStaysOpenWhenItWasNotOpenedByTheTile() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.NOTE)
            val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(app, MainActivity::class.java)).setup()
            fake.stop()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(!controller.get().isFinishing)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theSmallWidgetHasNothingBehindTheHerbUntilANoteRecordsThenADarkBoxInsideTheOutline() {
        val idle = render(QuickNoteWidget.views(app, RecordingState.Idle))
        // Idle nothing stands behind the herb and the label: no halo and no box.
        assertNull(idle.findViewById<View>(R.id.widget_root).background)
        assertEquals(View.GONE, idle.findViewById<View>(R.id.widget_pulse).visibility)
        assertEquals(R.drawable.ic_widget_herb, idle.imageRes(R.id.widget_icon))
        val running = render(QuickNoteWidget.views(app, RecordingState.Recording("n", System.currentTimeMillis(), NoteMode.NOTE)))
        // Recording: the dark box that stops inside the outline, so the outline is the outer edge.
        assertEquals(R.drawable.widget_rec_fill, shadowOf(running.findViewById<View>(R.id.widget_root).background).createdFromResId)
        assertEquals(R.drawable.ic_widget_herb_rec, running.imageRes(R.id.widget_icon))
        assertFadesTwoSeconds(running.findViewById(R.id.widget_pulse))
    }

    @Test fun theLauncherIconAndTheWidgetsFollowThePhoneTheme() {
        fun colours(prefix: String, night: Boolean): Map<String, Int> {
            val config = android.content.res.Configuration(app.resources.configuration)
            config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (night) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO)
            val themed = app.createConfigurationContext(config)
            return R.color::class.java.fields.filter { it.name.startsWith(prefix) }
                .associate { it.name to themed.getColor(it.getInt(null)) }
        }
        // The launcher icon follows the phone theme with the same values as the widgets.
        val launcherLight = colours("launcher_", night = false)
        val launcherDark = colours("launcher_", night = true)
        assertEquals(4, launcherLight.size)
        assertEquals(launcherLight.keys, launcherDark.keys)
        for (name in launcherLight.keys) assertTrue("$name is equal in both themes", launcherLight.getValue(name) != launcherDark.getValue(name))
        assertEquals(0xFFF3EFE8.toInt(), launcherLight.getValue("launcher_paper"))
        assertEquals(0xFFD9700F.toInt(), launcherLight.getValue("launcher_ember"))
        // The dark icon: a pale herb with an orange microphone on the dark paper.
        assertEquals(0xFF16181C.toInt(), launcherDark.getValue("launcher_paper"))
        assertEquals(0xFFF29A3A.toInt(), launcherDark.getValue("launcher_ember"))
        val light = colours("icon_", night = false)
        val dark = colours("icon_", night = true)
        assertTrue(light.size >= 12)
        assertEquals(light.keys, dark.keys)
        for (name in light.keys) assertTrue("$name is equal in both themes", light.getValue(name) != dark.getValue(name))
        assertEquals(0xFFF3EFE8.toInt(), light.getValue("icon_paper"))
        assertEquals(0xFF16181C.toInt(), dark.getValue("icon_paper"))
    }

    @Test fun theTileShowsTheHerbAndAStopSquareWhileANoteRuns() {
        assertEquals(R.drawable.ic_tile_herb, tileIcon(running = false))
        assertEquals(R.drawable.ic_tile_herb_rec, tileIcon(running = true))
    }

    @Test fun theTileSaysRecordingWhileANoteRunsOrStarts() {
        val recording = RecordingState.Recording("n", 0, NoteMode.NOTE)
        for (state in listOf(recording, RecordingState.Starting)) {
            val look = tileLook(state)
            assertEquals(android.service.quicksettings.Tile.STATE_ACTIVE, look.tileState)
            assertEquals("Recording note", app.getString(look.label))
            assertEquals("Tap to stop", app.getString(look.hint))
            assertEquals(R.drawable.ic_tile_herb_rec, look.icon)
        }
        val idle = tileLook(RecordingState.Idle)
        assertEquals(android.service.quicksettings.Tile.STATE_INACTIVE, idle.tileState)
        assertEquals("New note", app.getString(idle.label))
        assertEquals("Tap to record", app.getString(idle.hint))
        assertEquals(R.drawable.ic_tile_herb, idle.icon)
    }

    @Test fun theTileOpensTheAppOnTheRecordScreenWithARequestToStartANote() {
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
        .putExtra("nl.elegast.app.extra.RECORD_MODE", NoteMode.NOTE.id)
        .putExtra("nl.elegast.app.extra.SHOWN_RECORDING", shownRecording)
        .putExtra("nl.elegast.app.extra.FROM_TILE", true)

    @Test fun anIntentFromAnotherAppCannotStartANote() {
        ElegastSource.override = fake
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java, foreignRequest(false)).setup()
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            controller.newIntent(foreignRequest(false))
            assertEquals(emptyList<NoteMode>(), fake.startCalls)
            assertEquals(0, fake.stopCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun anIntentFromAnotherAppCannotStopANote() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.NOTE)
            val controller = Robolectric.buildActivity(MainActivity::class.java, foreignRequest(true)).setup()
            controller.newIntent(foreignRequest(true))
            assertEquals(0, fake.stopCalls)
            assertTrue(fake.recordingState.value is RecordingState.Recording)
            // The screen does not close the app when this note ends either: it was not the tile that asked.
            fake.stop()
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
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
            // Made again with the tile's intent and no new tap: nothing starts.
            controller.recreate()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
            // A request from before the screen was made again is not taken by it either.
            tileLaunch(app, RecordingState.Idle)
            controller.recreate()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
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

    @Test fun theSmallWidgetTapStartsANote() {
        ElegastSource.override = fake
        try {
            val intent = Intent(app, QuickNoteActivity::class.java)
            Robolectric.buildActivity(QuickNoteActivity::class.java, intent).create().get()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theAppStartsANoteAtOnceWhenTheTileAsksForOne() {
        ElegastSource.override = fake
        try {
            Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, RecordingState.Idle)).create().get()
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theAppStopsTheRunningNoteWhenTheTileAsksWhileANoteRuns() {
        ElegastSource.override = fake
        try {
            fake.start(NoteMode.NOTE)
            Robolectric.buildActivity(MainActivity::class.java, tileLaunch(app, fake.recordingState.value)).create().get()
            assertEquals(1, fake.stopCalls)
            assertEquals(listOf(NoteMode.NOTE), fake.startCalls)
        } finally {
            ElegastSource.override = null
        }
    }

    @Test fun theTileStopsEveryRecordingItselfAndOpensTheScreenToStart() {
        assertEquals(TileTap.OPEN_SCREEN, tileTap(RecordingState.Idle))
        assertEquals(TileTap.OPEN_SCREEN, tileTap(RecordingState.Starting))
        assertEquals(TileTap.STOP_HERE, tileTap(RecordingState.Recording("n", 0, NoteMode.NOTE)))
        assertEquals(TileTap.STOP_HERE, tileTap(RecordingState.Recording("n", 0, NoteMode.MEETING)))
    }
}

/** The transparent screen of the widgets: a tap while a note records stops it, saves it and closes. */
@RunWith(AndroidJUnit4::class)
class QuickNoteStopTest {
    private val fake = FakeElegast()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        grantRecordPermissions()
        ElegastSource.override = fake
        TileRequests.take()
    }

    @After fun tearDown() {
        ElegastSource.override = null
    }

    private fun open(mode: NoteMode, shownRecording: Boolean): QuickNoteActivity {
        val intent = Intent(app, QuickNoteActivity::class.java)
            .putExtra(QuickNoteActivity.EXTRA_MODE, mode.id)
            .putExtra(QuickNoteActivity.EXTRA_SHOWN_RECORDING, shownRecording)
        return Robolectric.buildActivity(QuickNoteActivity::class.java, intent).create().get()
    }

    @Test fun aWidgetTapWhileANoteRecordsStopsItAndClosesWithoutACard() {
        fake.start(NoteMode.NOTE)
        val activity = open(NoteMode.NOTE, shownRecording = true)
        assertTrue(activity.isFinishing)
        assertEquals(1, fake.stopCalls)
        assertEquals(RecordingState.Idle, fake.recordingState.value)
        assertEquals("note-1", fake.noteList().single().summary.id)
    }

    @Test fun aWidgetTapWhileAMeetingRecordsStopsItToo() {
        fake.start(NoteMode.MEETING)
        val activity = open(NoteMode.NOTE, shownRecording = true)
        assertTrue(activity.isFinishing)
        assertEquals(1, fake.stopCalls)
        assertEquals(NoteMode.MEETING, fake.noteList().single().summary.mode)
    }
}
