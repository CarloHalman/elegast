package nl.elegast.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import nl.elegast.app.ui.LocalAppearance
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.WaveStyle
import nl.elegast.app.ui.clock
import nl.elegast.core.Elegast
import nl.elegast.core.RecordingState

/**
 * The waveform with the timer under it, centred. It keeps its height whether or not a note is recorded, so nothing moves. The sound level
 * is read 20 times a second, and the newest levels make the bars.
 */
@Composable
internal fun Meter(elegast: Elegast, state: RecordingState) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val active = state is RecordingState.Recording
    val now = remember { mutableLongStateOf(AppClock.now()) }
    val levels = remember { mutableStateListOf<Float>() }
    LaunchedEffect(state) {
        levels.clear()
        while (state is RecordingState.Recording) {
            now.longValue = AppClock.now()
            levels.add(elegast.inputLevel.value)
            if (levels.size > MAX_LEVELS) levels.removeAt(0)
            delay(LEVEL_TICK_MS)
        }
    }
    // Whole seconds, so the clock builds the meter again once a second; the levels are read only when the bars are drawn.
    val seconds by remember(state) {
        derivedStateOf { if (state is RecordingState.Recording) (now.longValue - state.startedAtMillis).coerceAtLeast(0) / 1000 else 0L }
    }
    Column(Modifier.recordWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Waveform(active, levels, LocalAppearance.current.wave, if (active) p.accentText else p.muted, Modifier.fillMaxWidth().height(36.dp).testTag("waveform"))
        Box(Modifier.fillMaxWidth().heightIn(min = 36.dp), contentAlignment = Alignment.Center) {
            // Tabular digits, so the time does not move sideways as it counts.
            Text(clock(seconds * 1000), style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.Center, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** The phase of a waveform that does not move. */
private val STILL_PHASE: State<Float> = object : State<Float> {
    override val value = 0f
}

/** The input level is read 20 times a second. */
private const val LEVEL_TICK_MS = 50L

/** More than the widest row of bars needs. */
private const val MAX_LEVELS = 120

/** The height of a bar in silence, as a part of the full height. */
private const val QUIET_BAR = 0.06f

/**
 * A moving picture while a note is recorded, a flat line otherwise. The bars show the sound [levels], newest on the
 * right; the dots and the line only show that the recording runs.
 */
@Composable
private fun Waveform(active: Boolean, levels: List<Float>, style: WaveStyle, color: Color, modifier: Modifier) {
    // The phase is read when drawing, so the moving styles redraw at every frame without building the meter again.
    val phaseState: State<Float> = if (active && style != WaveStyle.BARS) {
        val transition = rememberInfiniteTransition(label = "wave")
        transition.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    } else {
        STILL_PHASE
    }
    Canvas(modifier) {
        val phase = phaseState.value
        val w = size.width
        val h = size.height
        fun level(i: Int): Float = if (!active) QUIET_BAR else (0.18f + 0.82f * abs(sin(phase + i * 0.55f) * sin(phase * 0.5f + i * 0.21f)))
        when (style) {
            WaveStyle.BARS -> {
                val gap = 5.dp.toPx()
                val bar = 3.dp.toPx()
                val count = ((w + gap) / (bar + gap)).toInt().coerceAtLeast(1)
                val spacing = if (count > 1) (w - bar) / (count - 1) else 0f
                for (i in 0 until count) {
                    val heard = levels.getOrNull(levels.size - count + i) ?: 0f
                    val bh = (h * (QUIET_BAR + (1 - QUIET_BAR) * heard)).coerceAtLeast(bar)
                    drawRoundRect(color, Offset(i * spacing, (h - bh) / 2), androidx.compose.ui.geometry.Size(bar, bh), androidx.compose.ui.geometry.CornerRadius(bar / 2))
                }
            }
            WaveStyle.DOTS -> {
                val gap = 10.dp.toPx()
                val count = (w / gap).toInt().coerceAtLeast(1)
                for (i in 0 until count) {
                    val r = (1.5.dp.toPx() + 3.dp.toPx() * level(i))
                    drawCircle(color, r, Offset(gap / 2 + i * gap, h / 2))
                }
            }
            WaveStyle.LINE -> {
                val path = Path()
                val steps = 60
                for (i in 0..steps) {
                    val x = w * i / steps
                    val amp = if (active) h * 0.35f * (0.4f + 0.6f * abs(sin(phase * 0.5f + i * 0.1f))) else 0f
                    val y = h / 2 + amp * sin(phase * 2 + i * 0.35f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
