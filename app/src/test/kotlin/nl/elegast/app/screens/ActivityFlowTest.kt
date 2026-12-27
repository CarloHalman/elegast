package nl.elegast.app.screens

import nl.elegast.app.*

import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ThemeMode
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The whole app in its activity: back in every step and a rotation (the activity is made again) in every screen. */
@RunWith(AndroidJUnit4::class)
class ActivityFlowTest {
    private val fake = FakeElegast().also {
        it.setNotes(
            testNote("n1", "Call the plumber", text = "Call the plumber about the leak", tags = listOf("home")),
            testNote("n2", "Budget review", text = "The budget is fine", language = "nl", tags = listOf("work")),
        )
        it.setTags(testTag("a", "home", noteCount = 1, aliases = listOf("home", "house")), testTag("b", "work", noteCount = 1))
        it.setModel(ModelState.Ready(640L * 1024 * 1024))
        it.setModels(nl.elegast.core.ModelInfo("m1", "Test model", listOf("en"), 466L * 1024 * 1024, ModelState.Ready(640L * 1024 * 1024), active = true))
    }
    private val setup = object : ExternalResource() {
        override fun before() {
            grantRecordPermissions()
            setDefaultRecordAction(nl.elegast.core.NoteMode.NOTE)
            ElegastSource.override = fake
            AppClock.source = { TEST_CLOCK_START + compose.mainClock.currentTime }
            freshAppearanceStore()
        }

        override fun after() {
            ElegastSource.override = null
            AppClock.source = System::currentTimeMillis
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(setup).around(compose)
    private val rule get() = compose

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun rotate() {
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
    }

    private fun click(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    private fun field(index: Int = 0) = rule.onAllNodes(hasSetTextAction())[index]

    private fun openLibrary() = click("Library")
    private fun openSettings() {
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
    }

    // Back in every step.

    @Test fun backWalksTheWholeStackDown() {
        rule.onNodeWithText("Note").assertIsDisplayed()
        openSettings()
        click("Tags")
        click("home")
        field(0).assertFieldText("home")
        back()
        rule.onNodeWithText("New tag").assertIsDisplayed()
        back()
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        click("Audio storage")
        rule.onNodeWithText("Do not keep audio").assertIsDisplayed()
        back()
        click("Transcription models")
        rule.onNodeWithText("Test model").assertIsDisplayed()
        back()
        click("Appearance")
        rule.onNodeWithText("ACCENT COLOUR").assertIsDisplayed()
        back()
        rule.onNodeWithText("Export notes").assertIsDisplayed()
        back()
        rule.onNodeWithText("Note").assertIsDisplayed()
        openLibrary()
        click("Call the plumber")
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
        back()
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        back()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun theBackArrowsDoTheSameAsTheBackGesture() {
        openLibrary()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Note").assertIsDisplayed()
        openSettings()
        click("Tags")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Appearance").assertIsDisplayed()
    }

    @Test fun backOnTheRecordScreenLeavesTheApp() {
        back()
        assertTrue(rule.activity.isFinishing || rule.activity.isDestroyed)
    }

    @Test fun backOnTheTagStepSavesAndStaysInTheApp() {
        fake.start(NoteMode.NOTE)
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        field().performTextInput("by back")
        back()
        assertEquals(listOf("note-1" to "by back"), fake.finishTaggingCalls.map { it.first to it.second })
        assertFalse(rule.activity.isFinishing)
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun aFinishedNoteTakesYouToItsTagStepFromAnyScreen() {
        openSettings()
        click("Tags")
        fake.start(NoteMode.NOTE)
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        back()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun backFromADeleteDialogKeepsTheNote() {
        openLibrary()
        click("Call the plumber")
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete this note?").assertIsDisplayed()
        back()
        assertTrue(fake.deleted.isEmpty())
    }

    // A rotation in every screen.

    @Test fun rotationOnTheRecordScreenKeepsTheIdleScreen() {
        rotate()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun rotationWhileRecordingKeepsRecording() {
        rule.onNodeWithText("Note").performClick()
        rule.waitForIdle()
        rotate()
        rule.onNodeWithText("Stop").assertIsDisplayed()
        assertEquals(1, fake.recordingsStarted)
        assertTrue(fake.recordingState.value is RecordingState.Recording)
        assertTrue(fake.stopCalls.isEmpty())
    }

    @Test fun rotationWhileRecordingKeepsTheLiveWords() {
        rule.onNodeWithText("Note").performClick()
        fake.setLive("Remind me to call the plumber")
        rule.waitForIdle()
        rotate()
        rule.onNodeWithText("Remind me to call the plumber").assertIsDisplayed()
    }

    @Test fun rotationInTheTagStepKeepsTheTypedWordsAndSavesThemOnce() {
        fake.start(NoteMode.NOTE)
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        field().performTextInput("kept")
        rotate()
        assertTrue("a rotation saves nothing", fake.finishTaggingCalls.isEmpty())
        field().assertFieldText("kept")
        click("OK")
        assertEquals(listOf("note-1" to "kept"), fake.finishTaggingCalls.map { it.first to it.second })
        assertEquals(1, fake.noteList().first { it.summary.id == "note-1" }.summary.tags.count { it == "kept" })
    }

    @Test fun rotationInAnEmptyTagStepKeepsTheStepOpen() {
        fake.start(NoteMode.NOTE)
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        rotate()
        rule.onNodeWithText("Add tags").assertIsDisplayed()
        assertTrue(fake.finishTaggingCalls.isEmpty())
        assertEquals("note-1", fake.tagPrompt.value)
    }

    @Test fun rotationInTheTagStepKeepsTheTickedTags() {
        fake.start(NoteMode.NOTE)
        fake.stop(withTagStep = true)
        rule.waitForIdle()
        rule.onNodeWithText("work").performClick()
        rotate()
        assertTrue("a rotation saves nothing", fake.finishTaggingCalls.isEmpty())
        click("OK")
        assertEquals(listOf(Triple("note-1", "", listOf("b"))), fake.finishTaggingCalls)
    }

    @Test fun rotationInTheLibraryKeepsTheScreen() {
        openLibrary()
        rotate()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Note").assertIsDisplayed()
    }

    @Test fun rotationInTheLibraryKeepsTheSearchText() {
        openLibrary()
        field().performTextInput("plumber")
        rule.waitForIdle()
        rotate()
        field().assertFieldText("plumber")
        rule.onAllNodesWithText("Budget review").assertCountEquals(0)
    }

    @Test fun rotationInTheLibraryKeepsTheFilter() {
        openLibrary()
        rule.onNodeWithContentDescription("Filter notes").performClick()
        rule.waitForIdle()
        rule.menuItem("Language").performClick()
        rule.waitForIdle()
        rule.menuItem("Nederlands").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
        rotate()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
    }

    @Test fun rotationInTheLibraryKeepsTheSelection() {
        openLibrary()
        rule.onNodeWithText("Budget review").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rotate()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test fun rotationInANoteKeepsTheNote() {
        openLibrary()
        click("Call the plumber")
        rotate()
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
        back()
        rule.onNodeWithText("Budget review").assertIsDisplayed()
    }

    // A record request of the tile or a tag step never drops text typed by hand.

    /** A tap on the tile reaches the screen that is open, as the system delivers it. */
    private fun tapTile() {
        rule.runOnUiThread {
            TileRequests.post(TileRequest(shownRecording = false))
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, Intent(rule.activity, MainActivity::class.java).setAction(TileRequests.ACTION))
        }
        rule.waitForIdle()
    }

    private fun typeAnEdit() {
        openLibrary()
        click("Call the plumber")
        rule.onNodeWithContentDescription("Edit text").performClick()
        field(0).performTextReplacement("Typed by hand")
        rule.waitForIdle()
    }

    @Test fun aTapOnTheTileKeepsAnUnsavedHandEdit() {
        typeAnEdit()
        tapTile()
        assertEquals(listOf(NoteMode.QUICK), fake.startCalls)
        // The record screen is on top, and the edit is below it.
        rule.onAllNodesWithText("Typed by hand").assertCountEquals(0)
        back()
        field(0).assertFieldText("Typed by hand")
        back()
        rule.dialogButton("Discard").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
    }

    @Test fun aTapOnTheTileStillClearsTheScreensWhenNothingIsUnsaved() {
        openLibrary()
        click("Call the plumber")
        tapTile()
        back()
        assertTrue(rule.activity.isFinishing)
    }

    @Test fun theTileNoteEndsWithoutRemovingTheTaskOverAnUnsavedHandEdit() {
        typeAnEdit()
        tapTile()
        fake.stop(withTagStep = false)
        rule.waitForIdle()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(rule.activity.isFinishing)
        assertTrue(shadowOf(rule.activity).isTaskMovedToBack)
        back()
        field(0).assertFieldText("Typed by hand")
    }

    @Test fun theTileNoteStillClosesTheAppWhenNothingIsUnsaved() {
        openLibrary()
        click("Call the plumber")
        tapTile()
        fake.stop(withTagStep = false)
        rule.waitForIdle()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(rule.activity.isFinishing)
    }

    @Test fun aTagStepKeepsAnUnsavedHandEdit() {
        typeAnEdit()
        fake.setPrompt("n2")
        rule.waitForIdle()
        rule.onAllNodesWithText("Typed by hand").assertCountEquals(0)
        fake.setPrompt(null)
        rule.waitForIdle()
        back()
        field(0).assertFieldText("Typed by hand")
    }

    @Test fun anEditThatIsSavedOrDiscardedDoesNotHoldTheScreensBack() {
        typeAnEdit()
        rule.onNodeWithContentDescription("Cancel editing").performClick()
        rule.dialogButton("Discard").performClick()
        rule.waitForIdle()
        tapTile()
        back()
        assertTrue(rule.activity.isFinishing)
    }

    @Test fun rotationInSettingsKeepsTheScreenAndTheTheme() {
        openSettings()
        rule.onNodeWithContentDescription("Dark").performClick()
        rule.waitForIdle()
        rotate()
        rule.onNodeWithText("Export notes").assertIsDisplayed()
        assertEquals(ThemeMode.DARK, AppearanceStore.get(rule.activity).state.value.theme)
    }

    @Test fun theBarIconsSuitTheThemeFromTheStartAndAfterASwitch() {
        fun lightBars() = rule.activity.window.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars }
        assertTrue("dark icons on the light palette", lightBars())
        openSettings()
        rule.onNodeWithContentDescription("Dark").performClick()
        rule.waitForIdle()
        assertFalse("light icons on the dark palette", lightBars())
        rotate()
        assertFalse("still light icons once the screen is made again", lightBars())
    }

    @Test fun exportFromSettingsOpensTheMassExportAndGoesBack() {
        openSettings()
        click("Export notes")
        rule.onNodeWithText("2 notes match").assertIsDisplayed()
        rule.onNodeWithText("Export 2 notes").assertIsDisplayed()
        back()
        rule.onNodeWithText("Export notes").assertIsDisplayed()
    }

    @Test fun exportFromTheNoteScreenOpensTheExportOfThatNote() {
        openLibrary()
        click("Call the plumber")
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Export").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Export this note").assertIsDisplayed()
        rule.onNodeWithText("This note has audio").assertIsDisplayed()
        click("Export this note")
        assertEquals(listOf(listOf("n1")), fake.exports)
        back()
        rule.onNodeWithText("Call the plumber about the leak").assertIsDisplayed()
    }

    @Test fun rotationOnTheExportScreenKeepsTheSwitches() {
        openLibrary()
        click("Call the plumber")
        rule.onNodeWithContentDescription("More actions").performClick()
        rule.onNodeWithText("Export").performClick()
        rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.isToggleable())[1].performClick()
        rule.waitForIdle()
        rotate()
        rule.onAllNodes(androidx.compose.ui.test.isToggleable())[1].assertIsOff()
        rule.onNodeWithText("Export this note").assertIsDisplayed()
    }

    @Test fun rotationInAppearanceKeepsTheScreenAndTheChoices() {
        openSettings()
        click("Appearance")
        click("Teal")
        rotate()
        rule.onNodeWithText("ACCENT COLOUR").assertIsDisplayed()
        assertEquals(nl.elegast.app.ui.Accent.TEAL, AppearanceStore.get(rule.activity).state.value.accent)
    }

    @Test fun rotationInTheTagListKeepsTheScreen() {
        openSettings()
        click("Tags")
        rotate()
        rule.onNodeWithText("New tag").assertIsDisplayed()
        back()
        rule.onNodeWithText("Appearance").assertIsDisplayed()
    }

    @Test fun rotationWhileAddingATagKeepsTheTypedLabel() {
        openSettings()
        click("Tags")
        click("New tag")
        field().performTextInput("garden")
        rotate()
        field().assertFieldText("garden")
    }

    @Test fun rotationOnATagPageKeepsThePageAndTheEditedText() {
        openSettings()
        click("Tags")
        click("home")
        field(1).performTextReplacement("Things at home")
        rotate()
        field(0).assertFieldText("home")
        field(1).assertFieldText("Things at home")
    }

    @Test fun rotationOnTheAudioPageKeepsTheTypedLimit() {
        openSettings()
        click("Audio storage")
        field(0).performTextReplacement("3")
        rotate()
        rule.onNodeWithText("Do not keep audio").assertIsDisplayed()
        field(0).assertFieldText("3")
    }

    @Test fun rotationOnTheModelPageKeepsTheTypedAddress() {
        openSettings()
        click("Transcription models")
        click("Get another model")
        field().performTextReplacement("https://example.org/m.tar.bz2")
        rotate()
        rule.onNodeWithText("YOUR OWN LINK OR FILE").assertIsDisplayed()
        field().assertFieldText("https://example.org/m.tar.bz2")
    }

    @Test fun repeatedRotationsStayOnTheSameScreen() {
        openSettings()
        click("Tags")
        repeat(5) { rotate() }
        rule.onNodeWithText("New tag").assertIsDisplayed()
    }
}
