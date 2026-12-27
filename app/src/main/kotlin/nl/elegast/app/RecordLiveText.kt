package nl.elegast.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import nl.elegast.app.ui.LocalAppearance
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.clock
import nl.elegast.app.ui.touchTarget
import nl.elegast.core.Elegast
import nl.elegast.core.ModelState
import nl.elegast.core.RecordingState
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

/** What the empty record screen says about the speech model, or null when it is ready. */
@StringRes
internal fun modelHint(model: ModelState): Int? = when (model) {
    is ModelState.Ready -> null
    is ModelState.Downloading, is ModelState.Unpacking -> R.string.hint_model_downloading
    is ModelState.Failed -> R.string.hint_model_failed
    else -> R.string.hint_model_missing
}

@Composable
internal fun LiveTranscript(elegast: Elegast, recording: RecordingState, modifier: Modifier, onModels: () -> Unit) {
    val live by elegast.liveTranscript.collectAsStateWithLifecycle()
    val tentative by elegast.liveTentative.collectAsStateWithLifecycle()
    val model by elegast.modelState.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val size = LocalAppearance.current.liveTextSize.sp.sp
    // Each paragraph fades by the time since it last changed, also after the note has ended.
    val lines = remember(live) { LiveLines.shared.update(live.split(PARAGRAPH_BREAK).map { it.trim() }.filter { it.isNotEmpty() }, AppClock.now()) }
    // The fade clock is read when the lines are drawn: a tick only redraws them, and the screen is built again only when
    // a line has faded out.
    val now = remember { mutableLongStateOf(AppClock.now()) }
    val shown by remember(lines) { derivedStateOf { lines.filter { LineFade.alpha(now.longValue - it.changedAtMillis) > 0f } } }
    val fading = shown.isNotEmpty()
    LaunchedEffect(lines, fading) {
        while (fading) {
            now.longValue = AppClock.now()
            delay(LineFade.TICK_MS)
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.verticalGradient(0f to Color.Transparent, (44.dp.toPx() / this.size.height).coerceIn(0f, 1f) to Color.Black),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = m.d(16)), reverseLayout = true) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(m.d(12))) {
                    val hint = modelHint(model)
                    if (shown.isEmpty() && recording == RecordingState.Idle && hint != null) {
                        // A tap on the hint opens the models page, where the model is downloaded or tried again.
                        val why = (model as? ModelState.Failed)?.let { failureText(LocalContext.current, it.reason) }.orEmpty()
                        Text(
                            stringResource(hint, why),
                            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.hint_model_open), onClick = onModels).touchTarget(),
                            color = p.muted,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    shown.forEach { line ->
                        Text(
                            // Words the next reading may still change are lighter and slanted: not by colour alone.
                            withTentative(line.text, if (line === lines.last()) tentative else "", SpanStyle(color = p.muted, fontStyle = FontStyle.Italic)),
                            Modifier.graphicsLayer { alpha = LineFade.alpha(now.longValue - line.changedAtMillis) },
                            fontSize = size,
                            lineHeight = size * 1.5f,
                        )
                    }
                }
            }
        }
    }
}

/** [paragraph] with its last words, [tentative], in [style]. Plain when [tentative] is not the end of it. */
internal fun withTentative(paragraph: String, tentative: String, style: SpanStyle): AnnotatedString {
    val tail = tentative.trim()
    if (tail.isEmpty() || !paragraph.endsWith(tail)) return AnnotatedString(paragraph)
    return buildAnnotatedString {
        append(paragraph.dropLast(tail.length))
        withStyle(style) { append(tail) }
    }
}

/** Splits the live transcript into paragraphs. */
private val PARAGRAPH_BREAK = Regex("\\n\\s*\\n|\\n")
