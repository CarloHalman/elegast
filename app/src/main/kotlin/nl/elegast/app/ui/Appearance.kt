package nl.elegast.app.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.annotation.StringRes
import nl.elegast.app.R

enum class ThemeMode(@StringRes val label: Int) { SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark) }

enum class AppFont(@StringRes val label: Int) { MONO(R.string.font_mono), SANS(R.string.font_sans), SERIF(R.string.font_serif) }

enum class Density(@StringRes val label: Int, val factor: Float) {
    COMPACT(R.string.density_compact, 0.75f),
    NORMAL(R.string.density_normal, 1f),
    AIRY(R.string.density_airy, 1.3f),
}

enum class WaveStyle(@StringRes val label: Int) { BARS(R.string.wave_bars), LINE(R.string.wave_line), DOTS(R.string.wave_dots) }

enum class LiveTextSize(@StringRes val label: Int, val sp: Float) {
    SMALL(R.string.size_small, 14f),
    MEDIUM(R.string.size_medium, 17f),
    LARGE(R.string.size_large, 20f),
}

/** The three colours of one accent: the fill, the text on the fill and the accent as text on the page. */
class AccentColors(fill: Long, on: Long, text: Long) {
    val fill = Color(0xFF000000 or fill)
    val on = Color(0xFF000000 or on)
    val text = Color(0xFF000000 or text)
}

enum class Accent(@StringRes val label: Int, val light: AccentColors, val dark: AccentColors) {
    BLUE(R.string.accent_blue, AccentColors(0x0A5FD0, 0xFFFFFF, 0x0A5FD0), AccentColors(0x5AA2FF, 0x08101C, 0x7AB8FF)),
    SKY(R.string.accent_sky, AccentColors(0x56B4E9, 0x0B1520, 0x0B6A9E), AccentColors(0x56B4E9, 0x0B1520, 0x7CC4F0)),
    NAVY(R.string.accent_navy, AccentColors(0x1B3A8F, 0xFFFFFF, 0x1B3A8F), AccentColors(0x7B98EE, 0x08101C, 0x9DB4F2)),
    TEAL(R.string.accent_teal, AccentColors(0x0E7C86, 0xFFFFFF, 0x0B7580), AccentColors(0x3CC2CF, 0x06161A, 0x5FD3DE)),
    GREEN(R.string.accent_green, AccentColors(0x007A5A, 0xFFFFFF, 0x007A5A), AccentColors(0x2FC29B, 0x06150F, 0x4FD3AE)),
    YELLOW(R.string.accent_yellow, AccentColors(0xF0E442, 0x111111, 0x7A6A00), AccentColors(0xF0E442, 0x111111, 0xF0E442)),
    AMBER(R.string.accent_amber, AccentColors(0xF29A1F, 0x111111, 0xA85300), AccentColors(0xF2A650, 0x111111, 0xF2A650)),
    VERMILLION(R.string.accent_vermillion, AccentColors(0xC25400, 0xFFFFFF, 0xA84700), AccentColors(0xFF8A3D, 0x111111, 0xFF9D5C)),
    BROWN(R.string.accent_brown, AccentColors(0x7A4A1D, 0xFFFFFF, 0x7A4A1D), AccentColors(0xC99362, 0x111111, 0xD9A97B)),
    PINK(R.string.accent_pink, AccentColors(0xCC79A7, 0x111111, 0x9C3F72), AccentColors(0xE08FBB, 0x111111, 0xE08FBB)),
    SLATE(R.string.accent_slate, AccentColors(0x5B6675, 0xFFFFFF, 0x4D5765), AccentColors(0x9BA6B5, 0x111111, 0xB4BDCA)),
    BLACK(R.string.accent_black, AccentColors(0x12161C, 0xFFFFFF, 0x12161C), AccentColors(0xF2F4F7, 0x111111, 0xF2F4F7)),
}

/** Corner sizes in dp for one step of the corner radius slider: boxes, big buttons and small parts. */
data class Corners(val box: Int, val button: Int, val part: Int) {
    companion object {
        const val MAX_STEP = 10
        private val steps = listOf(
            Corners(0, 0, 0), Corners(2, 4, 2), Corners(4, 8, 4), Corners(6, 12, 6), Corners(8, 16, 8), Corners(10, 22, 12),
            Corners(12, 28, 16), Corners(14, 36, 20), Corners(18, 48, 28), Corners(22, 64, 999), Corners(28, 999, 999),
        )

        fun forStep(step: Int): Corners = steps[step.coerceIn(0, MAX_STEP)]
    }
}

/** How the app looks. These settings belong to the screens only, the core knows nothing of them. */
data class Appearance(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val accent: Accent = Accent.BLUE,
    val font: AppFont = AppFont.MONO,
    val density: Density = Density.NORMAL,
    val radius: Int = 3,
    val wave: WaveStyle = WaveStyle.BARS,
    val liveTextSize: LiveTextSize = LiveTextSize.MEDIUM,
)

/** The enum entry with this name, or [fallback] when the name is missing or unknown. */
inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: fallback

/** Keeps the [Appearance] in the app's own preferences. */
class AppearanceStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val state: StateFlow<Appearance> = mutable

    private fun read(): Appearance {
        val d = Appearance()
        return Appearance(
            theme = enumOrDefault(prefs.getString("theme", null), d.theme),
            accent = enumOrDefault(prefs.getString("accent", null), d.accent),
            font = enumOrDefault(prefs.getString("font", null), d.font),
            density = enumOrDefault(prefs.getString("density", null), d.density),
            radius = prefs.getInt("radius", d.radius).coerceIn(0, Corners.MAX_STEP),
            wave = enumOrDefault(prefs.getString("wave", null), d.wave),
            liveTextSize = enumOrDefault(prefs.getString("live_text_size", null), d.liveTextSize),
        )
    }

    fun update(change: (Appearance) -> Appearance) {
        val next = change(mutable.value)
        mutable.value = next
        prefs.edit()
            .putString("theme", next.theme.name)
            .putString("accent", next.accent.name)
            .putString("font", next.font.name)
            .putString("density", next.density.name)
            .putInt("radius", next.radius)
            .putString("wave", next.wave.name)
            .putString("live_text_size", next.liveTextSize.name)
            .apply()
    }

    companion object {
        @Volatile
        private var instance: AppearanceStore? = null

        fun get(context: Context): AppearanceStore =
            instance ?: synchronized(this) { instance ?: AppearanceStore(context.applicationContext).also { instance = it } }
    }
}
