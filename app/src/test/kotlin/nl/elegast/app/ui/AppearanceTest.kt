package nl.elegast.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test
    fun defaultsAreSystemBlueMonoNormalAndStepThree() {
        val a = Appearance()
        assertEquals(ThemeMode.SYSTEM, a.theme)
        assertEquals(Accent.BLUE, a.accent)
        assertEquals(AppFont.MONO, a.font)
        assertEquals(Density.NORMAL, a.density)
        assertEquals(3, a.radius)
        assertEquals(WaveStyle.BARS, a.wave)
        assertEquals(LiveTextSize.MEDIUM, a.liveTextSize)
    }

    @Test
    fun radiusStepThreeIsSixTwelveSix() {
        assertEquals(Corners(6, 12, 6), Corners.forStep(3))
    }

    @Test
    fun radiusStepsStayInsideTheTable() {
        assertEquals(Corners(0, 0, 0), Corners.forStep(-4))
        assertEquals(Corners(28, 999, 999), Corners.forStep(99))
    }

    @Test
    fun unknownOrMissingNamesFallBack() {
        assertEquals(ThemeMode.DARK, enumOrDefault("DARK", ThemeMode.SYSTEM))
        assertEquals(ThemeMode.SYSTEM, enumOrDefault("PURPLE", ThemeMode.SYSTEM))
        assertEquals(ThemeMode.SYSTEM, enumOrDefault(null, ThemeMode.SYSTEM))
    }

    @Test
    fun everyAccentHasReadableTextOnItsFill() {
        fun luminance(c: androidx.compose.ui.graphics.Color) = 0.2126 * c.red + 0.7152 * c.green + 0.0722 * c.blue
        for (accent in Accent.entries) for (set in listOf(accent.light, accent.dark)) {
            assertTrue("${accent.name} fill and text on it are too close", kotlin.math.abs(luminance(set.fill) - luminance(set.on)) > 0.25)
        }
    }

    @Test
    fun lightAndDarkPalettesDiffer() {
        val a = Appearance()
        assertNotEquals(palette(a, dark = false).bg, palette(a, dark = true).bg)
        assertEquals(Accent.BLUE.dark.fill, palette(a, dark = true).accent)
    }

    @Test
    fun clockShowsHoursOnlyFromOneHour() {
        assertEquals("01:23", clock(83_000))
        assertEquals("1:01:23", clock(3_683_000))
    }
}
