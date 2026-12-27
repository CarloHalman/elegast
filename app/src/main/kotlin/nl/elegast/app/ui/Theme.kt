package nl.elegast.app.ui

import android.app.UiModeManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

/** The colours of the screens, light or dark, with the chosen accent. */
class Palette(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    /** The edge of a control or a box: at least 3:1 against the background and the surface, in both themes. */
    val border: Color,
    val text: Color,
    val muted: Color,
    /** Orange: the record button while recording. */
    val rec: Color,
    val onRec: Color,
    /** First and second marker colour, for example quick and meeting. */
    val mark1: Color,
    val mark2: Color,
    val scrim: Color,
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
)

/** Sizes that follow the density and the corner radius settings. */
class Metrics(val density: Float, val box: Dp, val button: Dp, val part: Dp) {
    /** [value] dp stretched by the density. */
    fun d(value: Int): Dp = (value * density).dp

    val boxShape get() = RoundedCornerShape(box)
    val partShape get() = RoundedCornerShape(part)
}

val LocalPalette = staticCompositionLocalOf<Palette> { error("No palette") }
val LocalMetrics = staticCompositionLocalOf<Metrics> { error("No metrics") }
val LocalAppearance = staticCompositionLocalOf { Appearance() }

fun palette(appearance: Appearance, dark: Boolean): Palette {
    val a = if (dark) appearance.accent.dark else appearance.accent.light
    return if (dark) {
        Palette(
            true, Color(0xFF12151A), Color(0xFF1C2128), Color(0xFF667383), Color(0xFFEEF1F5), Color(0xFF9BA6B5),
            Color(0xFFF2A650), Color(0xFF111111), Color(0xFF6DB0FF), Color(0xFFF2A650), Color(0x9E000000),
            a.fill, a.on, a.text,
        )
    } else {
        Palette(
            false, Color(0xFFFFFFFF), Color(0xFFF2F4F7), Color(0xFF7A8594), Color(0xFF12161C), Color(0xFF545E6D),
            Color(0xFFC96F00), Color(0xFF111111), Color(0xFF0A5FD0), Color(0xFFA85300), Color(0x730A0E14),
            a.fill, a.on, a.text,
        )
    }
}

private fun typography(font: AppFont): Typography {
    val family = when (font) {
        AppFont.MONO -> FontFamily.Monospace
        AppFont.SANS -> FontFamily.SansSerif
        AppFont.SERIF -> FontFamily.Serif
    }
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family),
    )
}

/** Whether [appearance] shows the dark palette, [systemDark] standing for the phone's theme. */
fun isDark(appearance: Appearance, systemDark: Boolean): Boolean = when (appearance.theme) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * Gives the window the background of the palette the app shows, [dark] or light, before the first frame, so the launch
 * follows the theme chosen in the app and not only the phone's. From Android 12 the theme is also handed to the system
 * as the app's night mode, which draws the launch screen with it from then on; [ThemeMode.SYSTEM] follows the phone.
 * The system only makes the screen again when that mode really changes, so once after a new theme choice.
 */
fun ComponentActivity.showLaunchBackground(appearance: Appearance, dark: Boolean) {
    window.setBackgroundDrawable(ColorDrawable(palette(appearance, dark).bg.toArgb()))
    if (Build.VERSION.SDK_INT >= 31) {
        val mode = when (appearance.theme) {
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
    }
}

/** The bar style each activity has, so a theme that did not change is not applied again. Used on the main thread only. */
private val edgeToEdgeDark = java.util.WeakHashMap<ComponentActivity, Boolean>()

/**
 * Draws the activity behind the system bars, with bar icons that suit the [dark] or light palette. An activity calls it
 * before its first content, so the first frame is laid out once; [ElegastTheme] calls it again when the theme changes.
 */
fun ComponentActivity.showEdgeToEdge(dark: Boolean) {
    if (edgeToEdgeDark[this] == dark) return
    edgeToEdgeDark[this] = dark
    val style = if (dark) {
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    } else {
        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
    }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}

@Composable
fun ElegastTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = isDark(appearance, isSystemInDarkTheme())
    val p = palette(appearance, dark)
    val corners = Corners.forStep(appearance.radius)
    val metrics = Metrics(appearance.density.factor, corners.box.dp, corners.button.dp, corners.part.dp)
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent,
        onPrimary = p.onAccent,
        secondary = p.mark2,
        tertiary = p.rec,
        background = p.bg,
        onBackground = p.text,
        surface = p.bg,
        onSurface = p.text,
        surfaceVariant = p.surface,
        onSurfaceVariant = p.muted,
        surfaceContainer = p.bg,
        surfaceContainerLow = p.bg,
        surfaceContainerHigh = p.bg,
        surfaceContainerHighest = p.surface,
        surfaceContainerLowest = p.bg,
        outline = p.border,
        outlineVariant = p.border,
        error = p.mark2,
        scrim = p.scrim,
    )
    val activity = LocalContext.current as? ComponentActivity
    DisposableEffect(activity, dark) {
        activity?.showEdgeToEdge(dark)
        onDispose { }
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = typography(appearance.font),
        shapes = Shapes(
            extraSmall = metrics.partShape,
            small = metrics.partShape,
            medium = metrics.boxShape,
            large = metrics.boxShape,
            extraLarge = RoundedCornerShape((corners.box * 2).dp),
        ),
    ) {
        CompositionLocalProvider(LocalPalette provides p, LocalMetrics provides metrics, LocalAppearance provides appearance) {
            Surface(color = p.bg, contentColor = p.text, content = content)
        }
    }
}

val ellipsis = TextOverflow.Ellipsis
