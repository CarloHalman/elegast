package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density as ScreenDensity
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.ui.Accent
import nl.elegast.app.ui.AppFont
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.Density
import nl.elegast.app.ui.ThemeMode
import nl.elegast.app.ui.WaveStyle
import nl.elegast.core.FailureReason
import nl.elegast.core.Elegast
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode
import nl.elegast.core.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsHomeTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private lateinit var store: AppearanceStore
    private val calls = mutableListOf<String>()

    @Before fun freshStore() {
        store = freshAppearanceStore()
    }

    private fun show() {
        rule.setScreenWithStore(store) { appearance ->
            SettingsHome(
                fake, appearance, store,
                onBack = { calls += "back" },
                onAppearance = { calls += "appearance" },
                onTags = { calls += "tags" },
                onAudio = { calls += "audio" },
                onModel = { calls += "model" },
                onExportAll = { calls += "export" },
            )
        }
        rule.waitForIdle()
    }

    @Test fun everyRowShowsItsSummary() {
        fake.setTags(testTag("a", "home"), testTag("b", "work"))
        fake.setModel(ModelState.Ready(640_000_000L))
        show()
        rule.onNodeWithText("Blue, Mono, Normal").assertIsDisplayed()
        rule.onNodeWithText("2 tags").assertIsDisplayed()
        rule.onNodeWithText("Audio: 10 GB, 6 months. Notes: no limit").assertIsDisplayed()
        rule.onNodeWithText("Ready, 640 MB").assertIsDisplayed()
    }

    @Test fun theModelsRowShowsADownloadWhileTheActiveModelIsNotOnThePhone() {
        fake.setModel(ModelState.Missing)
        fake.setModels(
            ModelInfo("p", "Parakeet", listOf("en"), 1, ModelState.Missing, active = true),
            ModelInfo("w", "Whisper", listOf("en"), 1, ModelState.Downloading(1, 2), active = false),
        )
        show()
        rule.onNodeWithText("Downloading").assertIsDisplayed()
        rule.onAllNodesWithText("Not on this phone").assertCountEquals(0)
        fake.setModels(
            ModelInfo("p", "Parakeet", listOf("en"), 1, ModelState.Missing, active = true),
            ModelInfo("w", "Whisper", listOf("en"), 1, ModelState.Unpacking(1, 2), active = false),
        )
        rule.waitForIdle()
        rule.onNodeWithText("Unpacking").assertIsDisplayed()
    }

    @Test fun summariesFollowTheCore() {
        fake.setSettings(Settings(maxAudioBytes = null, maxAudioAgeMonths = 1))
        fake.setTags(testTag("a", "home"))
        show()
        rule.onNodeWithText("1 tag").assertIsDisplayed()
        rule.onNodeWithText("Audio: no size limit, 1 month. Notes: no limit").assertIsDisplayed()
        rule.onNodeWithText("Not on this phone").assertIsDisplayed()
        fake.setSettings(Settings(maxNoteBytes = 5_000_000L, maxNoteAgeMonths = 12))
        rule.waitForIdle()
        rule.onNodeWithText("Audio: 10 GB, 6 months. Notes: 5 MB, 12 months").assertIsDisplayed()
        fake.setSettings(Settings(keepNoAudio = true))
        fake.setModel(ModelState.Downloading(1, 2))
        rule.waitForIdle()
        rule.onNodeWithText("Audio: not kept. Notes: no limit").assertIsDisplayed()
        rule.onNodeWithText("Downloading").assertIsDisplayed()
        fake.setModel(ModelState.Failed("no network"))
        rule.waitForIdle()
        rule.onNodeWithText("Failed").assertIsDisplayed()
    }

    @Test fun liveWordsAreOnAndCanBeSwitchedOff() {
        show()
        rule.onNodeWithText("Live words").assertIsDisplayed()
        rule.onNode(isToggleable()).assertIsOn()
        rule.onNode(isToggleable()).performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), fake.liveWordsCalls)
        rule.onNode(isToggleable()).assertIsOff()
    }

    private fun languageModel(takesLanguage: Boolean) = ModelInfo(
        "m1", "Test model", listOf("nl", "en", "es"), 1L shl 28, ModelState.Ready(1L shl 29), active = true, takesLanguage = takesLanguage,
    )

    @Test fun theSpeechLanguageFollowsThePhoneAndCanBePickedByItsOwnName() {
        fake.setModels(languageModel(takesLanguage = true))
        show()
        rule.onNodeWithText("Language").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Phone language. Applies from the next note.").assertIsDisplayed()
        rule.onNodeWithText("Language").performClick()
        rule.waitForIdle()
        rule.menuItem("Phone language").assertIsDisplayed()
        rule.menuItem("English").assertIsDisplayed()
        rule.menuItem("Spanish").assertIsDisplayed()
        rule.menuItem("Dutch").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(listOf<String?>("nl"), fake.speechLanguageCalls)
        rule.onNodeWithText("Dutch. Applies from the next note.").assertIsDisplayed()
        rule.onNodeWithText("Language").performClick()
        rule.waitForIdle()
        rule.menuItem("Phone language").performClick()
        rule.waitForIdle()
        assertEquals(listOf<String?>("nl", null), fake.speechLanguageCalls)
    }

    @Test fun aChoiceTheActiveModelDoesNotReadShowsAsThePhoneLanguage() {
        fake.setSettings(Settings(speechLanguage = "sv"))
        fake.setModels(languageModel(takesLanguage = true))
        show()
        rule.onNodeWithText("Phone language. Applies from the next note.").performScrollTo().assertIsDisplayed()
    }

    @Test fun aModelThatFindsTheLanguageItselfLeavesTheLanguageRowOff() {
        fake.setModels(languageModel(takesLanguage = false))
        show()
        rule.onNodeWithText("Not needed: Test model finds the language itself").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Language").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Dutch").assertCountEquals(0)
        assertTrue(fake.speechLanguageCalls.isEmpty())
    }

    @Test fun theDefaultRecordActionStartsAsQuickNoteAndCanBeChanged() {
        show()
        rule.onNodeWithText("Default record action").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Quick note").assertIsDisplayed()
        rule.onNodeWithText("Default record action").performClick()
        rule.waitForIdle()
        rule.menuItem("Meeting").assertIsDisplayed().assertIsEnabled()
        rule.menuItem("Note").assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Note").assertIsDisplayed()
        assertEquals(NoteMode.NOTE, RecordPrefs(ApplicationProvider.getApplicationContext()).defaultAction)
    }

    @Test fun rowsOpenTheirPages() {
        show()
        rule.onNodeWithText("Export notes").performClick()
        rule.onNodeWithText("Appearance").performClick()
        rule.onNodeWithText("Tags").performClick()
        rule.onNodeWithText("Storage").performClick()
        rule.onNodeWithText("Transcription models").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("export", "appearance", "tags", "audio", "model", "back"), calls)
    }

    @Test fun theInstalledVersionIsShownAtTheBottom() {
        show()
        rule.onNodeWithText("Version", substring = true).performScrollTo().assertIsDisplayed()
        val expected = versionLine(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        assertTrue(expected, Regex("""Version \S+ \(\d+\)""").matches(expected))
        rule.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test fun themeButtonsChangeTheTheme() {
        show()
        rule.onNodeWithContentDescription("Dark").performClick()
        rule.waitForIdle()
        assertEquals(ThemeMode.DARK, store.state.value.theme)
        rule.onNodeWithContentDescription("Light").performClick()
        rule.waitForIdle()
        assertEquals(ThemeMode.LIGHT, store.state.value.theme)
        rule.onNodeWithContentDescription("System").performClick()
        rule.waitForIdle()
        assertEquals(ThemeMode.SYSTEM, store.state.value.theme)
    }
}

@RunWith(AndroidJUnit4::class)
class AppearanceScreenTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var store: AppearanceStore
    private var backs = 0

    @Before fun freshStore() {
        store = freshAppearanceStore()
    }

    private fun show() {
        rule.setScreenWithStore(store) { appearance -> AppearanceScreen(appearance, store) { backs++ } }
        rule.waitForIdle()
    }

    @Test fun showsEveryChoice() {
        show()
        for (label in listOf("THEME", "ACCENT COLOUR", "FONT", "DENSITY", "CORNER RADIUS", "WAVEFORM", "TRANSCRIPT TEXT SIZE", "PREVIEW")) {
            rule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithText("Remind me to call the plumber about the leak under the sink.").performScrollTo().assertIsDisplayed()
    }

    @Test fun choicesAreStored() {
        show()
        rule.onNodeWithText("Teal").performScrollTo().performClick()
        rule.onNodeWithText("Serif").performScrollTo().performClick()
        rule.onNodeWithText("Airy").performScrollTo().performClick()
        rule.onNodeWithText("Dots").performScrollTo().performClick()
        rule.onNodeWithText("Large").performScrollTo().performClick()
        rule.waitForIdle()
        val a = store.state.value
        assertEquals(Accent.TEAL, a.accent)
        assertEquals(AppFont.SERIF, a.font)
        assertEquals(Density.AIRY, a.density)
        assertEquals(WaveStyle.DOTS, a.wave)
        assertEquals(nl.elegast.app.ui.LiveTextSize.LARGE, a.liveTextSize)
        rule.onNodeWithText("Teal").assertExists()
    }

    @Test fun everyAccentCanBePicked() {
        show()
        for (accent in Accent.entries) {
            rule.onNodeWithText(text(accent.label)).performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(accent, store.state.value.accent)
        }
    }

    @Test fun everyDensityFontAndWaveformRenders() {
        show()
        for (font in AppFont.entries) { rule.onNodeWithText(text(font.label)).performScrollTo().performClick(); rule.waitForIdle() }
        for (density in Density.entries) { rule.onNodeWithText(text(density.label)).performScrollTo().performClick(); rule.waitForIdle() }
        for (wave in WaveStyle.entries) { rule.onNodeWithText(text(wave.label)).performScrollTo().performClick(); rule.waitForIdle() }
        assertEquals(WaveStyle.entries.last(), store.state.value.wave)
        rule.onNodeWithText("Remind me to call the plumber about the leak under the sink.").assertExists()
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

@RunWith(AndroidJUnit4::class)
class AudioStorageScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0

    private fun show() {
        rule.setScreen { AudioStorageScreen(fake) { backs++ } }
        rule.waitForIdle()
    }

    private fun fields() = rule.onAllNodes(hasSetTextAction())

    /** The chip [label] of one limit: `audio-size`, `audio-age`, `note-size` or `note-age`. */
    private fun chip(limit: String, label: String) = rule.onNode(hasText(label) and isSelectable() and hasAnyAncestor(hasTestTag("limit:$limit")))

    @Test fun showsTheLimitsAndWhatIsInUse() {
        fake.setKeptBytes(3_000_000_000L)
        show()
        rule.onNodeWithText(size(3_000_000_000L), substring = true).assertIsDisplayed()
        rule.onNodeWithText("of 10 GB").assertIsDisplayed()
        fields()[0].assertFieldText("10")
        fields()[1].assertFieldText("6")
        rule.onNodeWithText("Saved").assertIsDisplayed()
        rule.onNodeWithText("All changes saved").assertIsDisplayed()
        rule.onAllNodesWithText("Save").assertCountEquals(0)
        rule.onAllNodesWithText("Revert").assertCountEquals(0)
    }

    @Test fun theBarStaysWhenNoLimitIsChosen() {
        show()
        chip("audio-age", "No limit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithText("Revert").assertIsDisplayed()
        rule.onNodeWithText("Unsaved changes").assertIsDisplayed()
        rule.onAllNodesWithText("Saved").assertCountEquals(0)
    }

    @Test fun revertPutsTheSavedLimitsBack() {
        show()
        fields()[0].performTextReplacement("2")
        rule.waitForIdle()
        rule.onNodeWithText("Revert").performClick()
        rule.waitForIdle()
        fields()[0].assertFieldText("10")
        rule.onNodeWithText("Saved").assertIsDisplayed()
        assertTrue(fake.audioLimitCalls.isEmpty())
    }

    @Test fun aFullLimitReadsTheSameGigabytesInUseAndInTotal() {
        fake.setKeptBytes(10_000_000_000L)
        show()
        rule.onNodeWithText("10 GB").assertIsDisplayed()
        rule.onNodeWithText("of 10 GB").assertIsDisplayed()
        fields()[0].assertFieldText("10")
    }

    @Test fun aSizeBelowWhatIsInUseSaysHowMuchIsDeleted() {
        // 2 GB of limit is 2 * 1024^3 bytes, so this leaves exactly one decimal gigabyte over it.
        fake.setKeptBytes(2L * 1_000_000_000L + 1_000_000_000L)
        show()
        fields()[0].performTextReplacement("2")
        rule.waitForIdle()
        rule.onNodeWithText("Deletes about ${size(1_000_000_000L)} of audio").assertIsDisplayed()
    }

    @Test fun badInputKeepsTheBarAndDisablesSave() {
        show()
        fields()[0].performTextReplacement("abc")
        rule.waitForIdle()
        rule.onNodeWithText("Fix the fields above").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("Revert").assertIsDisplayed()
    }

    @Test fun aLooserLimitIsSavedAtOnce() {
        show()
        fields()[0].performTextReplacement("20")
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(20L * 1_000_000_000L to 6), fake.audioLimitCalls)
    }

    @Test fun aStricterLimitAsksFirst() {
        show()
        fields()[1].performTextReplacement("2")
        rule.waitForIdle()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Use these limits?").assertIsDisplayed()
        assertTrue(fake.audioLimitCalls.isEmpty())
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.audioLimitCalls.isEmpty())
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(10L * 1_000_000_000L to 2), fake.audioLimitCalls)
    }

    private fun inDialog(text: String, substring: Boolean = false) = rule.onNode(hasText(text, substring = substring) and hasAnyAncestor(isDialog()))

    @Test fun backWithUnsavedLimitsAsksAndSavingKeepsThem() {
        show()
        fields()[0].performTextReplacement("20")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save the new limits?").assertIsDisplayed()
        assertEquals(0, backs)
        inDialog("Save").performClick()
        rule.waitForIdle()
        assertEquals(listOf(20L * 1_000_000_000L to 6), fake.audioLimitCalls)
        assertEquals(1, backs)
    }

    @Test fun backWithUnsavedLimitsCanDiscardThem() {
        show()
        fields()[0].performTextReplacement("20")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        inDialog("Discard").performClick()
        rule.waitForIdle()
        assertTrue(fake.audioLimitCalls.isEmpty())
        assertEquals(1, backs)
    }

    @Test fun backWithNothingChangedLeavesAtOnce() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Save the new limits?").assertCountEquals(0)
        assertEquals(1, backs)
    }

    @Test fun anInvalidFieldCannotBeSavedFromTheLeaveQuestion() {
        show()
        fields()[0].performTextReplacement("abc")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        inDialog("Save").assertIsNotEnabled()
        assertEquals(0, backs)
    }

    @Test fun noLimitChipEmptiesTheField() {
        show()
        // One No limit chip for each of the four limits.
        rule.onAllNodes(hasText("No limit") and isSelectable()).assertCountEquals(4)
        chip("audio-age", "No limit").performScrollTo().performClick()
        rule.waitForIdle()
        fields()[1].assertFieldText("")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(10L * 1_000_000_000L to null), fake.audioLimitCalls)
    }

    @Test fun badInputIsRefused() {
        show()
        fields()[0].performTextReplacement("abc")
        fields()[1].performTextReplacement("0")
        rule.waitForIdle()
        rule.onNodeWithText("Use a number, or leave it empty.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Use a whole number of 1 or more, or leave it empty.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsNotEnabled()
        for (bad in listOf("-1", "1e999", "99999999999999999999", "\uD83D\uDE00", "1.2.3", "\"1\"", " ")) {
            fields()[0].performTextReplacement(bad)
            rule.waitForIdle()
        }
        assertTrue(fake.audioLimitCalls.isEmpty())
    }

    @Test fun aCommaWorksAsDecimalPoint() {
        show()
        fields()[0].performTextReplacement("0,5")
        rule.waitForIdle()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(500_000_000L to 6), fake.audioLimitCalls)
    }

    @Test fun keepNoAudioAsksAndThenDisablesTheLimits() {
        show()
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Stop keeping audio?").assertIsDisplayed()
        rule.dialogButton("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.keepNoAudioCalls.isEmpty())
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.waitForIdle()
        rule.dialogButton("Delete audio").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true), fake.keepNoAudioCalls)
        rule.onNodeWithText("Saved").assertIsDisplayed()
        rule.onNodeWithText("Limits are off while audio is not kept").performScrollTo().assertIsDisplayed()
        rule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    @Test fun keepNoAudioCanBeSwitchedOffWithoutAsking() {
        fake.setSettings(Settings(keepNoAudio = true))
        show()
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), fake.keepNoAudioCalls)
    }

    // The notes section

    private fun tap(limit: String, label: String) {
        chip(limit, label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun theNotesSectionShowsWhatTheNotesTakeWithNoLimitsSet() {
        fake.setNoteBytes(2_500_000L)
        show()
        rule.onNodeWithText("Audio").assertIsDisplayed()
        rule.onNodeWithText("Notes").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(size(2_500_000L)).performScrollTo().assertIsDisplayed()
        fields()[2].assertFieldText("")
        fields()[3].assertFieldText("")
        chip("note-size", "No limit").assertIsSelected()
        chip("note-age", "No limit").assertIsSelected()
        rule.onNodeWithText("All changes saved").assertIsDisplayed()
    }

    @Test fun aPresetFillsItsFieldAndIsMarkedWithoutMovingTheField() {
        show()
        chip("note-size", "5").performScrollTo()
        val before = fields()[2].getBoundsInRoot()
        chip("note-size", "5").performClick()
        rule.waitForIdle()
        fields()[2].assertFieldText("5")
        assertEquals(before, fields()[2].getBoundsInRoot())
        chip("note-size", "5").assertIsSelected()
        chip("note-size", "No limit").assertIsNotSelected()
        chip("note-size", "1").assertIsNotSelected()
        // A value typed by hand marks its preset too, and the unit stands in the field.
        fields()[2].performTextReplacement("10")
        rule.waitForIdle()
        chip("note-size", "10").assertIsSelected()
        rule.onNode(hasText("MB") and hasAnyAncestor(hasTestTag("limit:note-size"))).assertExists()
        tap("audio-size", "20")
        fields()[0].assertFieldText("20")
        chip("audio-size", "20").assertIsSelected()
        chip("audio-size", "10").assertIsNotSelected()
    }

    @Test fun aNoteLimitAsksFirstAndSaysHowManyNotesGo() {
        fake.notesOver = 3
        show()
        tap("note-age", "1")
        rule.onNodeWithText("Deletes 3 notes now").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Use these limits?").assertIsDisplayed()
        inDialog("3 notes are deleted now", substring = true).assertIsDisplayed()
        inDialog("This cannot be undone", substring = true).assertIsDisplayed()
        assertTrue(fake.noteLimitCalls.isEmpty())
        rule.dialogButton("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.noteLimitCalls.isEmpty())
        fields()[3].assertFieldText("1")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(null to 1), fake.noteLimitCalls)
        assertEquals(null to 1, fake.notesOverCalls.last())
        assertTrue(fake.audioLimitCalls.isEmpty())
        rule.onNodeWithText("All changes saved").assertIsDisplayed()
    }

    @Test fun aNoteLimitThatDeletesNothingNowStillAsks() {
        show()
        fields()[2].performTextReplacement("20")
        rule.waitForIdle()
        rule.onNodeWithText("No note is over the new limits now").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        inDialog("No note is over these limits now", substring = true).assertIsDisplayed()
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(20_000_000L to null), fake.noteLimitCalls)
    }

    @Test fun aLooserNoteLimitIsSavedAtOnce() {
        fake.setSettings(Settings(maxNoteBytes = 5_000_000L, maxNoteAgeMonths = 6))
        show()
        fields()[2].assertFieldText("5")
        fields()[3].assertFieldText("6")
        tap("note-size", "No limit")
        rule.onNodeWithText("Notes: no size limit, 6 months").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Use these limits?").assertCountEquals(0)
        assertEquals(listOf(null to 6), fake.noteLimitCalls)
    }

    @Test fun revertPutsTheSavedNoteLimitsBack() {
        fake.setSettings(Settings(maxNoteBytes = 5_000_000L))
        show()
        fields()[2].performTextReplacement("1")
        tap("note-age", "10")
        rule.onNodeWithText("Revert").performClick()
        rule.waitForIdle()
        fields()[2].assertFieldText("5")
        fields()[3].assertFieldText("")
        rule.onNodeWithText("Saved").assertIsDisplayed()
        assertTrue(fake.noteLimitCalls.isEmpty())
    }

    @Test fun aNoteSizeBelowOneMegabyteIsRefused() {
        show()
        for (bad in listOf("0,5", "0", "-1", "abc")) {
            fields()[2].performTextReplacement(bad)
            rule.waitForIdle()
            rule.onNodeWithText("Use a number of 1 or more, or leave it empty.").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Save").assertIsNotEnabled()
        }
        fields()[2].performTextReplacement("1,5")
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(1_500_000L to null), fake.noteLimitCalls)
    }

    @Test fun oneSaveKeepsBothSectionsAndOneQuestionNamesBoth() {
        fake.notesOver = 2
        show()
        fields()[1].performTextReplacement("2")
        tap("note-age", "5")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        inDialog("2 notes are deleted now", substring = true).assertIsDisplayed()
        inDialog("Audio over the new limits is deleted now", substring = true).assertIsDisplayed()
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(10L * 1_000_000_000L to 2), fake.audioLimitCalls)
        assertEquals(listOf(null to 5), fake.noteLimitCalls)
    }

    @Test fun backWithAStricterNoteLimitAsksTwiceBeforeItSavesAndLeaves() {
        show()
        tap("note-age", "1")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Save the new limits?").assertIsDisplayed()
        inDialog("Save").performClick()
        rule.waitForIdle()
        assertEquals(0, backs)
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(null to 1), fake.noteLimitCalls)
        assertEquals(1, backs)
    }

    @Test fun whileNoAudioIsKeptTheNoteLimitsStillWork() {
        fake.setSettings(Settings(keepNoAudio = true))
        show()
        chip("audio-size", "5").assertIsNotEnabled()
        chip("note-size", "5").performScrollTo().assertIsEnabled()
        tap("note-size", "5")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.dialogButton("Save and delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf(5_000_000L to null), fake.noteLimitCalls)
        assertTrue(fake.audioLimitCalls.isEmpty())
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

/** The storage page on a small phone: every chip of every limit fits, with the normal font and with a large one. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp")
// Native graphics, so the text has the width of a real font.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StorageFitTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()

    private fun show(fontScale: Float) {
        rule.setScreen {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides ScreenDensity(density, fontScale)) { AudioStorageScreen(fake) {} }
        }
        rule.waitForIdle()
    }

    private fun labelOf(limit: String, label: String) =
        rule.onNode(hasText(label) and hasAnyAncestor(isSelectable()) and hasAnyAncestor(hasTestTag("limit:$limit")), useUnmergedTree = true)

    private fun assertEveryChipFits() {
        val width = rule.onRoot().getBoundsInRoot().right
        for ((index, limit) in listOf("audio-size", "audio-age", "note-size", "note-age").withIndex()) {
            rule.onNode(hasTestTag("limit:$limit")).performScrollTo()
            for (label in listOf("No limit", "1", "5", "10", "20")) {
                val chip = rule.onNode(hasText(label) and isSelectable() and hasAnyAncestor(hasTestTag("limit:$limit")))
                val bounds = chip.getBoundsInRoot()
                assertTrue("$limit $label within the screen", bounds.left >= 0.dp && bounds.right <= width)
                // A one line text with an ellipsis is laid out at the full width it may take, so the overflow flag of the
                // layout is always set; the width its line needs is compared with the width it got instead.
                val text = labelOf(limit, label).textLayout()
                val needed = text.multiParagraph.getLineRight(0) - text.multiParagraph.getLineLeft(0)
                assertFalse("$limit $label not cut off", text.isLineEllipsized(0) || needed > text.size.width + 0.5f)
            }
            val field = rule.onAllNodes(hasSetTextAction())[index].getBoundsInRoot()
            assertTrue("$limit field within the screen", field.left >= 0.dp && field.right <= width)
        }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.first()
    }

    @Test fun withTheNormalFontNoLimitStandsNextToItsField() {
        show(1f)
        assertEveryChipFits()
        for ((index, limit) in listOf("audio-size", "audio-age", "note-size", "note-age").withIndex()) {
            val field = rule.onAllNodes(hasSetTextAction())[index].performScrollTo().getBoundsInRoot()
            val noLimit = rule.onNode(hasText("No limit") and isSelectable() and hasAnyAncestor(hasTestTag("limit:$limit"))).getBoundsInRoot()
            assertTrue("$limit No limit on the line of the field", noLimit.top < field.bottom && noLimit.left >= field.right)
        }
    }

    @Test fun withALargeFontEveryChipStillFits() {
        show(1.3f)
        assertEveryChipFits()
    }

    @Test fun withTheLargestFontEveryChipStillFits() {
        show(2f)
        assertEveryChipFits()
    }
}

@RunWith(AndroidJUnit4::class)
class ModelScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    // The system file size format counts in decimal units.
    private val mb = 1_000_000L

    private fun info(id: String, name: String, state: ModelState, active: Boolean = false) =
        ModelInfo(id, name, listOf("en"), 466 * mb, state, active)

    private fun show() {
        rule.setScreen { ModelScreen(fake, { backs++ }) }
        rule.waitForIdle()
    }

    @Test fun aMissingActiveModelIsShownAndCanBeDownloaded() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true), info("z", "Zeta", ModelState.Missing))
        show()
        rule.onNodeWithText("No model is on this phone. New notes wait until one is downloaded.").assertIsDisplayed()
        rule.onNodeWithText("Not on this phone, 466 MB to download").assertIsDisplayed()
        rule.onNodeWithText("Zeta").assertDoesNotExist()
        rule.onNodeWithContentDescription("Get").performClick()
        assertEquals(listOf("download:a"), fake.modelCalls)
    }

    @Test fun oneListHoldsTheModelsOnThePhoneAndTheActiveOneIsMarked() {
        fake.setModels(
            info("a", "Alpha", ModelState.Ready(640 * mb), active = true),
            info("b", "Beta", ModelState.Ready(300 * mb)),
            info("c", "Gamma", ModelState.Missing),
        )
        show()
        rule.onNodeWithText("640 MB").assertIsDisplayed()
        rule.onNodeWithText("300 MB").assertIsDisplayed()
        rule.onNodeWithText("Gamma").assertDoesNotExist()
        rule.onNodeWithText("Models use ${size(940 * mb)} of this phone").assertIsDisplayed()
        // The mark is a word and a check, not only a colour.
        rule.onNodeWithText("Active").assertIsDisplayed()
        rule.onAllNodes(isSelectable() and isSelected()).assertCountEquals(1)
    }

    @Test fun oneTapOnAnotherCardMakesItActive() {
        fake.setModels(
            info("a", "Alpha", ModelState.Ready(640 * mb), active = true),
            info("b", "Beta", ModelState.Ready(300 * mb)),
        )
        show()
        rule.onNodeWithText("Beta").performClick()
        rule.waitForIdle()
        assertEquals(listOf("active:b"), fake.modelCalls)
        assertEquals("b", fake.settings.value.activeModelId)
        rule.onNodeWithText("Active").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete Alpha").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete Beta").assertDoesNotExist()
    }

    @Test fun downloadingShowsProgressAndCanBeCancelled() {
        fake.setModels(
            info("a", "Alpha", ModelState.Ready(640 * mb), active = true),
            info("b", "Beta", ModelState.Downloading(100 * mb, 466 * mb)),
        )
        show()
        rule.onNodeWithText("Downloading 100 MB of 466 MB").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(listOf("cancel:b"), fake.modelCalls)
    }

    @Test fun unknownTotalIsLeftOut() {
        fake.setModels(info("b", "Beta", ModelState.Downloading(5 * mb, 0)))
        show()
        rule.onNodeWithText("Downloading ${size(5 * mb)}").assertIsDisplayed()
        fake.setModels(info("b", "Beta", ModelState.Unpacking(5 * mb, 10 * mb)))
        rule.waitForIdle()
        rule.onNodeWithText("Unpacking ${size(5 * mb)} of ${size(10 * mb)}").assertIsDisplayed()
    }

    @Test fun failureIsShownAndCanBeRetried() {
        fake.setModels(info("b", "Beta", ModelState.Failed("Unable to resolve host", FailureReason.NO_NETWORK)))
        show()
        rule.onNodeWithText("Failed: No internet connection").assertIsDisplayed()
        rule.onNodeWithContentDescription("Try again").performClick()
        assertEquals(listOf("download:b"), fake.modelCalls)
    }

    @Test fun aModelIsDeletedOnlyAfterAsking() {
        fake.setModels(info("b", "Beta", ModelState.Ready(300 * mb), active = true), info("a", "Alpha", ModelState.Ready(640 * mb)))
        show()
        rule.onNodeWithContentDescription("Delete Beta").assertDoesNotExist()
        rule.onNodeWithContentDescription("Delete Alpha").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete Alpha?").assertIsDisplayed()
        rule.dialogButton("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.modelCalls.isEmpty())
        rule.onNodeWithContentDescription("Delete Alpha").performClick()
        rule.waitForIdle()
        rule.dialogButton("Delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete:a"), fake.modelCalls)
    }

    @Test fun theButtonAtTheBottomOpensTheAddPage() {
        var added = 0
        rule.setScreen { ModelScreen(fake, {}, onAdd = { added++ }) }
        rule.waitForIdle()
        rule.onNodeWithText("Get another model").performClick()
        assertEquals(1, added)
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

@RunWith(AndroidJUnit4::class)
class ModelAddScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0
    // The system file size format counts in decimal units.
    private val mb = 1_000_000L

    private fun info(id: String, name: String, state: ModelState, active: Boolean = false) =
        ModelInfo(id, name, listOf("en", "nl"), 466 * mb, state, active, "About $name.", "https://example.org/$id.tar.bz2")

    private fun show() {
        rule.setScreen { ModelAddScreen(fake) { backs++ } }
        rule.waitForIdle()
    }

    @Test fun theListOffersTheModelsThatAreNotOnThePhone() {
        fake.setModels(
            info("a", "Alpha", ModelState.Ready(640 * mb), active = true),
            info("b", "Beta", ModelState.Missing),
        )
        show()
        rule.onNodeWithText("Alpha").assertDoesNotExist()
        rule.onNodeWithText("Beta").assertIsDisplayed()
        rule.onNodeWithText("About Beta.").assertIsDisplayed()
        rule.onNodeWithText("466 MB, EN NL").assertIsDisplayed()
        rule.onNodeWithContentDescription("Download").performClick()
        assertEquals(listOf("download:b"), fake.modelCalls)
    }

    @Test fun aDownloadShowsItsProgressAndCanBeCancelled() {
        fake.setModels(info("b", "Beta", ModelState.Downloading(100 * mb, 466 * mb)))
        show()
        rule.onNodeWithText("Downloading 100 MB of 466 MB").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(listOf("cancel:b"), fake.modelCalls)
    }

    @Test fun whenEverythingIsOnThePhoneTheListSaysSo() {
        fake.setModels(info("a", "Alpha", ModelState.Ready(640 * mb), active = true))
        show()
        rule.onNodeWithText("Every model in the list is on this phone.").assertIsDisplayed()
    }

    @Test fun theDownloadFromYourOwnLinkSavesTheAddressFirst() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        show()
        rule.onNode(hasSetTextAction()).performTextReplacement("https://example.org/mine.tar.bz2")
        rule.waitForIdle()
        rule.onNodeWithText("Download from this link").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://example.org/mine.tar.bz2"), fake.modelUrls)
        assertEquals(listOf("download:a"), fake.modelCalls)
    }

    @Test fun importIsOnlyOfferedForAModelThatIsNotThereYet() {
        fake.setModels(info("a", "Alpha", ModelState.Ready(640 * mb), active = true))
        show()
        rule.onNodeWithText("Import a file").assertIsNotEnabled()
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        rule.waitForIdle()
        rule.onNodeWithText("Import a file").assertIsEnabled()
        fake.setModels(info("a", "Alpha", ModelState.Downloading(1, 2), active = true))
        rule.waitForIdle()
        rule.onNodeWithText("Import a file").assertIsNotEnabled()
    }

    @Test fun theAddressIsSavedBeforeADownload() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        show()
        rule.onNode(hasSetTextAction()).performTextReplacement("https://example.org/model.tar.bz2")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Download").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://example.org/model.tar.bz2"), fake.modelUrls)
        assertEquals(listOf("download:a"), fake.modelCalls)
    }

    @Test fun aLinkThatIsNotHttpsIsRefusedWithAMessageAndNothingIsDownloaded() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        show()
        rule.onNode(hasSetTextAction()).performTextReplacement("http://example.org/mine.tar.bz2")
        rule.waitForIdle()
        rule.onNodeWithText("Download from this link").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Only links that start with https:// are accepted. Nothing was downloaded.").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertFieldText("http://example.org/mine.tar.bz2")
        assertTrue(fake.modelCalls.isEmpty())
        // The card of the active model uses the same address, so it does not download either.
        rule.onNodeWithContentDescription("Download").performClick()
        rule.waitForIdle()
        assertTrue(fake.modelCalls.isEmpty())
        // Typing again clears the message, and a good link downloads.
        rule.onNode(hasSetTextAction()).performTextReplacement("https://example.org/mine.tar.bz2")
        rule.waitForIdle()
        rule.onAllNodesWithText("Only links that start with https:// are accepted. Nothing was downloaded.").assertCountEquals(0)
        rule.onNodeWithText("Download from this link").performClick()
        rule.waitForIdle()
        assertEquals(listOf("download:a"), fake.modelCalls)
    }

    @Test fun anEmptyAddressFallsBackToTheDefault() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        show()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Download").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertFieldText(Elegast.DEFAULT_MODEL_URL)
    }

    @Test fun anAddressWithQuotesAndEmojiIsKeptAsTyped() {
        fake.setModels(info("a", "Alpha", ModelState.Missing, active = true))
        show()
        val url = "https://example.org/a b\"c'd\uD83D\uDE00?x=1&y=%20"
        rule.onNode(hasSetTextAction()).performTextReplacement(url)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Download").performClick()
        rule.waitForIdle()
        assertEquals(listOf(url), fake.modelUrls)
    }

    @Test fun anAddressTypedIsSavedWhenThePageIsLeft() {
        rule.setScreen {
            val shown = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
            if (shown.value) ModelAddScreen(fake) { shown.value = false }
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("https://example.org/m.tar.bz2")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals("https://example.org/m.tar.bz2", fake.modelUrls.last())
        assertEquals(setOf("https://example.org/m.tar.bz2"), fake.modelUrls.toSet())
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

private fun size(bytes: Long): String = AudioLimits.formatSize(ApplicationProvider.getApplicationContext(), bytes)
