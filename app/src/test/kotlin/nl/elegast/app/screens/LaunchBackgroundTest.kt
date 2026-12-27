package nl.elegast.app.screens

import nl.elegast.app.*

import android.app.UiModeManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.elegast.app.ui.ThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The launch background follows the theme chosen in the app, not only the phone's light or dark setting. */
@RunWith(AndroidJUnit4::class)
class LaunchBackgroundTest {
    private val fake = FakeElegast()

    @Before fun setUp() {
        grantRecordPermissions()
        ElegastSource.override = fake
    }

    @After fun tearDown() {
        ElegastSource.override = null
        freshAppearanceStore()
    }

    private fun launch(theme: ThemeMode): Pair<Int, Int> {
        freshAppearanceStore().update { it.copy(theme = theme) }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val background = (activity.window.decorView.background as ColorDrawable).color
        val uiMode = ApplicationProvider.getApplicationContext<android.app.Application>().getSystemService(UiModeManager::class.java)
        return background to shadowOf(uiMode).applicationNightMode
    }

    @Test fun aDarkAppOnALightPhoneLaunchesDark() {
        val (background, nightMode) = launch(ThemeMode.DARK)
        assertEquals(0xFF12151A.toInt(), background)
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        assertEquals(UiModeManager.MODE_NIGHT_YES, nightMode)
    }

    @Test @Config(qualifiers = "+night") fun aLightAppOnADarkPhoneLaunchesLight() {
        val (background, nightMode) = launch(ThemeMode.LIGHT)
        assertEquals(0xFFFFFFFF.toInt(), background)
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        assertEquals(UiModeManager.MODE_NIGHT_NO, nightMode)
    }

    @Test @Config(qualifiers = "+night") fun theSystemThemeFollowsThePhone() {
        val (background, nightMode) = launch(ThemeMode.SYSTEM)
        assertEquals(0xFF12151A.toInt(), background)
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, nightMode)
    }
}
