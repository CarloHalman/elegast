package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsOff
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
import nl.elegast.core.Elegast
import nl.elegast.core.ModelState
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
        fake.setModel(ModelState.Ready(640L * 1024 * 1024))
        show()
        rule.onNodeWithText("Blue, Mono, Normal").assertIsDisplayed()
        rule.onNodeWithText("2 tags").assertIsDisplayed()
        rule.onNodeWithText("10 GB, 6 months").assertIsDisplayed()
        rule.onNodeWithText("Ready, 640 MB").assertIsDisplayed()
    }

    @Test fun summariesFollowTheCore() {
        fake.setSettings(Settings(maxAudioBytes = null, maxAudioAgeMonths = 1))
        fake.setTags(testTag("a", "home"))
        show()
        rule.onNodeWithText("1 tag").assertIsDisplayed()
        rule.onNodeWithText("no size limit, 1 month").assertIsDisplayed()
        rule.onNodeWithText("Not on this phone").assertIsDisplayed()
        fake.setSettings(Settings(keepNoAudio = true))
        fake.setModel(ModelState.Downloading(1, 2))
        rule.waitForIdle()
        rule.onNodeWithText("Audio is not kept").assertIsDisplayed()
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

    @Test fun rowsOpenTheirPages() {
        show()
        rule.onNodeWithText("Export notes").performClick()
        rule.onNodeWithText("Appearance").performClick()
        rule.onNodeWithText("Tags").performClick()
        rule.onNodeWithText("Audio storage").performClick()
        rule.onNodeWithText("Transcription model").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("export", "appearance", "tags", "audio", "model", "back"), calls)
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
            rule.onNodeWithText(accent.label).performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(accent, store.state.value.accent)
        }
    }

    @Test fun everyDensityFontAndWaveformRenders() {
        show()
        for (font in AppFont.entries) { rule.onNodeWithText(font.label).performScrollTo().performClick(); rule.waitForIdle() }
        for (density in Density.entries) { rule.onNodeWithText(density.label).performScrollTo().performClick(); rule.waitForIdle() }
        for (wave in WaveStyle.entries) { rule.onNodeWithText(wave.label).performScrollTo().performClick(); rule.waitForIdle() }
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

    @Test fun showsTheLimitsAndWhatIsInUse() {
        fake.setKeptBytes(3L * 1024 * 1024 * 1024)
        show()
        rule.onNodeWithText("3 GB").assertIsDisplayed()
        rule.onNodeWithText("of 10 GB").assertIsDisplayed()
        fields()[0].assertFieldText("10")
        fields()[1].assertFieldText("6")
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test fun aLooserLimitIsSavedAtOnce() {
        show()
        fields()[0].performTextReplacement("20")
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(20L * 1024 * 1024 * 1024 to 6), fake.audioLimitCalls)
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
        assertEquals(listOf(10L * 1024 * 1024 * 1024 to 2), fake.audioLimitCalls)
    }

    @Test fun noLimitChipEmptiesTheField() {
        show()
        rule.onAllNodesWithText("No limit").assertCountEquals(2)
        rule.onAllNodesWithText("No limit").onLast().performClick()
        rule.waitForIdle()
        fields()[1].assertFieldText("")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(10L * 1024 * 1024 * 1024 to null), fake.audioLimitCalls)
    }

    @Test fun badInputIsRefused() {
        show()
        fields()[0].performTextReplacement("abc")
        fields()[1].performTextReplacement("0")
        rule.waitForIdle()
        rule.onNodeWithText("Use a number, or leave it empty.").assertIsDisplayed()
        rule.onNodeWithText("Use a whole number of 1 or more, or leave it empty.").assertIsDisplayed()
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
        assertEquals(listOf(512L * 1024 * 1024 to 6), fake.audioLimitCalls)
    }

    @Test fun keepNoAudioAsksAndThenDisablesTheLimits() {
        show()
        rule.onNode(isToggleable()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Stop keeping audio?").assertIsDisplayed()
        rule.dialogButton("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.keepNoAudioCalls.isEmpty())
        rule.onNode(isToggleable()).performClick()
        rule.waitForIdle()
        rule.dialogButton("Delete audio").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true), fake.keepNoAudioCalls)
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNode(isToggleable()).assertIsOn()
    }

    @Test fun keepNoAudioCanBeSwitchedOffWithoutAsking() {
        fake.setSettings(Settings(keepNoAudio = true))
        show()
        rule.onNode(isToggleable()).performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), fake.keepNoAudioCalls)
    }

    @Test fun backArrowGoesBack() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}

@RunWith(AndroidJUnit4::class)
class ModelScreenTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private var backs = 0

    private fun show() {
        rule.setScreen { ModelScreen(fake) { backs++ } }
        rule.waitForIdle()
    }

    @Test fun missingModelCanBeDownloaded() {
        show()
        rule.onNodeWithText("Not on this phone. The download is about 466 MB and needs about 640 MB when unpacked.").assertIsDisplayed()
        rule.onNodeWithText("Download").assertIsEnabled().performClick()
        assertEquals(listOf("download"), fake.modelCalls)
        rule.onNodeWithText("Cancel").assertIsNotEnabled()
        rule.onNodeWithText("Delete the model").assertIsNotEnabled()
    }

    @Test fun downloadingCanBeCancelled() {
        fake.setModel(ModelState.Downloading(100L * 1024 * 1024, 466L * 1024 * 1024))
        show()
        rule.onNodeWithText("Downloading 100 MB of 466 MB").assertIsDisplayed()
        rule.onNodeWithText("Download").assertIsNotEnabled()
        rule.onNodeWithText("Import a file").assertIsNotEnabled()
        rule.onNodeWithText("Cancel").assertIsEnabled().performClick()
        assertEquals(listOf("cancel"), fake.modelCalls)
    }

    @Test fun unknownTotalIsLeftOut() {
        fake.setModel(ModelState.Downloading(5L * 1024 * 1024, 0))
        show()
        rule.onNodeWithText("Downloading 5 MB").assertIsDisplayed()
        fake.setModel(ModelState.Unpacking(5L * 1024 * 1024, 10L * 1024 * 1024))
        rule.waitForIdle()
        rule.onNodeWithText("Unpacking 5 MB of 10 MB").assertIsDisplayed()
    }

    @Test fun failureIsShownAndCanBeRetried() {
        fake.setModel(ModelState.Failed("no network"))
        show()
        rule.onNodeWithText("Failed: no network").assertIsDisplayed()
        rule.onNodeWithText("Download").assertIsEnabled()
    }

    @Test fun readyModelCanOnlyBeDeletedAfterAsking() {
        fake.setModel(ModelState.Ready(640L * 1024 * 1024))
        show()
        rule.onNodeWithText("Ready, 640 MB on this phone").assertIsDisplayed()
        rule.onNodeWithText("Download").assertIsNotEnabled()
        rule.onNodeWithText("Import a file").assertIsNotEnabled()
        rule.onNodeWithText("Delete the model").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete the model?").assertIsDisplayed()
        rule.dialogButton("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(fake.modelCalls.isEmpty())
        rule.onNodeWithText("Delete the model").performClick()
        rule.waitForIdle()
        rule.dialogButton("Delete").performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete"), fake.modelCalls)
    }

    @Test fun theAddressIsSavedBeforeADownload() {
        show()
        rule.onNode(hasSetTextAction()).performTextReplacement("https://example.org/model.tar.bz2")
        rule.waitForIdle()
        rule.onNodeWithText("Download").performClick()
        rule.waitForIdle()
        assertEquals(listOf("https://example.org/model.tar.bz2"), fake.modelUrls)
        assertEquals(listOf("download"), fake.modelCalls)
    }

    @Test fun anEmptyAddressFallsBackToTheDefault() {
        show()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.waitForIdle()
        rule.onNodeWithText("Download").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertFieldText(Elegast.DEFAULT_MODEL_URL)
    }

    @Test fun anAddressWithQuotesAndEmojiIsKeptAsTyped() {
        show()
        val url = "https://example.org/a b\"c'd\uD83D\uDE00?x=1&y=%20"
        rule.onNode(hasSetTextAction()).performTextReplacement(url)
        rule.waitForIdle()
        rule.onNodeWithText("Download").performClick()
        rule.waitForIdle()
        assertEquals(listOf(url), fake.modelUrls)
    }

    @Test fun anAddressTypedIsSavedWhenThePageIsLeft() {
        rule.setScreen {
            val shown = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
            if (shown.value) ModelScreen(fake) { shown.value = false }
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
