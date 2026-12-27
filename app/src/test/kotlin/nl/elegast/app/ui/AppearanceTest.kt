package nl.elegast.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    private companion object {
        const val TEXT = 4.5
        const val CONTROL = 3.0
    }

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

    /** WCAG relative luminance and contrast ratio, with the sRGB curve. */
    private fun ratio(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Double {
        fun lin(c: Float) = if (c <= 0.03928f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        fun lum(c: androidx.compose.ui.graphics.Color) = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
        val hi = maxOf(lum(a), lum(b))
        val lo = minOf(lum(a), lum(b))
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun assertRatio(min: Double, what: String, a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color) {
        val r = ratio(a, b)
        assertTrue("$what is $r, needs $min", r >= min)
    }

    @Test
    fun everyAccentHasReadableTextOnItsFill() {
        for (accent in Accent.entries) for ((theme, set) in listOf("light" to accent.light, "dark" to accent.dark)) {
            assertRatio(TEXT, "${accent.name} $theme text on its fill", set.on, set.fill)
        }
    }

    @Test
    fun textColoursMeetFourPointFiveOnTheBackgroundAndTheSurface() {
        for (dark in listOf(false, true)) {
            val p = palette(Appearance(), dark)
            for ((name, color) in listOf("text" to p.text, "muted" to p.muted, "error" to p.mark2, "marker" to p.mark1, "accent text" to p.accentText)) {
                assertRatio(TEXT, "dark=$dark $name on the background", color, p.bg)
                assertRatio(TEXT, "dark=$dark $name on the surface", color, p.surface)
            }
            assertRatio(TEXT, "dark=$dark text on the record button", p.onRec, p.rec)
        }
    }

    @Test
    fun accentTextIsReadableOnEveryAccentInBothThemes() {
        for (accent in Accent.entries) for (dark in listOf(false, true)) {
            val p = palette(Appearance(accent = accent), dark)
            assertRatio(TEXT, "${accent.name} dark=$dark accent text on the background", p.accentText, p.bg)
            assertRatio(TEXT, "${accent.name} dark=$dark accent text on the surface", p.accentText, p.surface)
        }
    }

    @Test
    fun bordersAndTheRecordButtonMeetThreeToOne() {
        for (dark in listOf(false, true)) {
            val p = palette(Appearance(), dark)
            assertRatio(CONTROL, "dark=$dark border on the background", p.border, p.bg)
            assertRatio(CONTROL, "dark=$dark border on the surface", p.border, p.surface)
            assertRatio(CONTROL, "dark=$dark record button on the background", p.rec, p.bg)
        }
    }

    @Test
    fun theAccentStandsOutFromTheBackgroundExceptForTheFewLightOnesThatCarryALabel() {
        // These light accents are pale on white. Their buttons always carry a text label and the selected state also a mark.
        val pale = setOf(Accent.SKY, Accent.YELLOW, Accent.AMBER, Accent.PINK)
        for (accent in Accent.entries) for (dark in listOf(false, true)) {
            if (!dark && accent in pale) continue
            val p = palette(Appearance(accent = accent), dark)
            assertRatio(CONTROL, "${accent.name} dark=$dark fill on the background", p.accent, p.bg)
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
