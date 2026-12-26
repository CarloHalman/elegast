package nl.elegast.app.screens

import nl.elegast.app.*

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.ui.Accent
import nl.elegast.app.ui.AppFont
import nl.elegast.app.ui.Appearance
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.Density
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.app.ui.LiveTextSize
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.ThemeMode
import nl.elegast.app.ui.WaveStyle
import nl.elegast.core.ModelInfo
import nl.elegast.core.ModelState
import nl.elegast.core.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Every screen in the light and the dark theme, and the look settings that change how a screen is drawn. */
@RunWith(AndroidJUnit4::class)
class ThemeTest {
    @get:Rule val rule = createComposeRule()
    private val fake = FakeElegast()
    private val store: AppearanceStore by lazy { freshAppearanceStore() }
    private var dark: Boolean? = null

    @Before fun setUp() {
        grantRecordPermissions()
        setDefaultRecordAction(nl.elegast.core.NoteMode.NOTE)
        store.state
        fake.setNotes(
            testNote("n1", "Call the plumber", text = "Call the plumber about the leak", tags = listOf("home")),
            testNote("n2", "Broken", NoteStatus.FAILED, text = "", error = "No model"),
        )
        fake.setTags(testTag("a", "home", noteCount = 1), testTag("b", "work"))
        fake.setModel(ModelState.Ready(1L shl 29))
        fake.setModels(ModelInfo("m1", "Test model", listOf("en"), 1L shl 28, ModelState.Ready(1L shl 29), active = true))
    }

    private fun render(theme: ThemeMode, expectDark: Boolean, expectText: String, screen: @Composable () -> Unit) {
        rule.setContent {
            ElegastTheme(Appearance(theme = theme)) {
                dark = LocalPalette.current.dark
                screen()
            }
        }
        rule.waitForIdle()
        assertEquals(expectDark, dark)
        rule.onNodeWithText(expectText).assertIsDisplayed()
    }

    private fun both(expectText: String, screen: @Composable () -> Unit, first: Boolean) {
        if (first) render(ThemeMode.LIGHT, false, expectText, screen) else render(ThemeMode.DARK, true, expectText, screen)
    }

    private val record: @Composable () -> Unit = { RecordScreen(fake, {}, {}) }
        private val library: @Composable () -> Unit = { LibraryScreen(fake, {}, {}, {}) }
    private val noteScreen: @Composable () -> Unit = { NoteScreen(fake, "n1", {}, {}) }
    private val settings: @Composable () -> Unit = { SettingsHome(fake, Appearance(), store, {}, {}, {}, {}, {}, {}) }
    private val appearance: @Composable () -> Unit = { AppearanceScreen(Appearance(), store) {} }
    private val tags: @Composable () -> Unit = { TagsScreen(fake, {}, {}) }
    private val tagPage: @Composable () -> Unit = { TagPage(fake, "a") {} }
    private val audio: @Composable () -> Unit = { AudioStorageScreen(fake) {} }
    private val model: @Composable () -> Unit = { ModelScreen(fake) {} }
    private val exportOne: @Composable () -> Unit = { ExportScreen(fake, listOf("n1"), {}, {}) }
    private val exportAll: @Composable () -> Unit = { ExportScreen(fake, null, {}, {}) }

    @Test fun recordLight() = both("Note", record, true)
    @Test fun recordDark() = both("Note", record, false)
    @Test fun tagStepLight() { fake.setPrompt("n1"); both("Add tags", record, true) }
    @Test fun tagStepDark() { fake.setPrompt("n1"); both("Add tags", record, false) }
    @Test fun libraryLight() = both("Call the plumber", library, true)
    @Test fun libraryDark() = both("Call the plumber", library, false)
    @Test fun noteLight() = both("Call the plumber about the leak", noteScreen, true)
    @Test fun noteDark() = both("Call the plumber about the leak", noteScreen, false)
    @Test fun settingsLight() = both("Export notes", settings, true)
    @Test fun settingsDark() = both("Export notes", settings, false)
    @Test fun appearanceLight() = both("ACCENT COLOUR", appearance, true)
    @Test fun appearanceDark() = both("ACCENT COLOUR", appearance, false)
    @Test fun tagsLight() = both("New tag", tags, true)
    @Test fun tagsDark() = both("New tag", tags, false)
    @Test fun tagPageLight() = both("MAIN LABEL", tagPage, true)
    @Test fun tagPageDark() = both("MAIN LABEL", tagPage, false)
    @Test fun audioLight() = both("Do not keep audio", audio, true)
    @Test fun audioDark() = both("Do not keep audio", audio, false)
    @Test fun modelLight() = both("ON THIS PHONE", model, true)
    @Test fun modelDark() = both("ON THIS PHONE", model, false)

    @Test fun exportOneLight() = both("Export this note", exportOne, true)
    @Test fun exportOneDark() = both("Export this note", exportOne, false)
    @Test fun exportAllLight() = both("Date range", exportAll, true)
    @Test fun exportAllDark() = both("Date range", exportAll, false)

    @Test fun systemThemeFollowsTheDayPhone() = render(ThemeMode.SYSTEM, false, "Note", record)

    @Test @Config(qualifiers = "+night") fun systemThemeFollowsTheNightPhone() = render(ThemeMode.SYSTEM, true, "Note", record)

    @Test @Config(qualifiers = "+night") fun aFixedLightThemeIgnoresTheNightPhone() = render(ThemeMode.LIGHT, false, "Note", record)

    @Test fun everyLookSettingRendersTheRecordScreenAndTheTagStep() {
        var look by mutableStateOf(Appearance())
        fake.setPrompt(null)
        rule.setContent { ElegastTheme(look) { RecordScreen(fake, {}, {}) } }
        fun check() {
            rule.waitForIdle()
            rule.onNodeWithText("Note").assertIsDisplayed()
        }
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) for (accent in Accent.entries) {
            look = Appearance(theme = theme, accent = accent)
            check()
        }
        look = Appearance()
        for (font in AppFont.entries) { look = look.copy(font = font); check() }
        for (density in Density.entries) { look = look.copy(density = density); check() }
        for (wave in WaveStyle.entries) { look = look.copy(wave = wave); fake.start(nl.elegast.core.NoteMode.QUICK); rule.waitForIdle(); rule.onNodeWithText("Stop").assertIsDisplayed(); fake.stop(false) }
        for (radius in 0..10) { look = look.copy(radius = radius); check() }
        for (size in LiveTextSize.entries) { look = look.copy(liveTextSize = size); check() }
    }
}
