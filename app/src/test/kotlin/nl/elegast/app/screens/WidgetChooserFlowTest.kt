package nl.elegast.app.screens

import nl.elegast.app.*

import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.core.NoteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The chooser the arrow of the 2 wide widget opens: a pick starts that note at once. */
@RunWith(AndroidJUnit4::class)
class WidgetChooserFlowTest {
    private val fake = FakeElegast()
    private val setup = object : ExternalResource() {
        override fun before() {
            grantRecordPermissions()
            ElegastSource.override = fake
            freshAppearanceStore()
        }

        override fun after() {
            ElegastSource.override = null
        }
    }
    private val compose = createAndroidComposeRule<WidgetChooserActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(setup).around(compose)

    @Test fun pickingNoteStartsANoteAtOnceThroughTheTransparentScreen() {
        compose.onNodeWithText("Note").performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivity
        assertEquals(QuickNoteActivity::class.java.name, started.component?.className)
        assertEquals(NoteMode.NOTE.id, started.getStringExtra(QuickNoteActivity.EXTRA_MODE))
        assertEquals(false, started.getBooleanExtra(QuickNoteActivity.EXTRA_SHOWN_RECORDING, true))
        assertTrue(compose.activity.isFinishing)
    }

    @Test fun pickingMeetingStartsAMeetingAtOnce() {
        compose.onNodeWithText("Meeting").performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivity
        assertEquals(QuickNoteActivity::class.java.name, started.component?.className)
        assertEquals(NoteMode.MEETING.id, started.getStringExtra(QuickNoteActivity.EXTRA_MODE))
        assertTrue(compose.activity.isFinishing)
    }
}
