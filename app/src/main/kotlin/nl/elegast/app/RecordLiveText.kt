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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.flow.flowOf
import nl.elegast.core.Elegast
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode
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
    val live by elegast.liveText.collectAsStateWithLifecycle()
    val model by elegast.modelState.collectAsStateWithLifecycle()
    // A meeting is split by speaker once it is read: its saved lines then take the place of the live ones, with who said them.
    val meetingId = live.noteId.takeIf { live.mode == NoteMode.MEETING }
    val meeting by remember(elegast, meetingId) { meetingId?.let(elegast::note) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val size = LocalAppearance.current.liveTextSize.sp.sp
    val lines = remember(live, meeting) { recentLines(live, meeting) }
    // Each line fades by its own age on the wall clock, also after the note has ended and while another screen was open.
    // The clock is read when the lines are drawn: a tick only redraws them, and the list is built again only when a
    // line has faded out. Nothing ticks once every line is gone.
    val now = remember { mutableLongStateOf(AppClock.now()) }
    val shown by remember(lines) { derivedStateOf { lines.filter { LineAge.alpha(now.longValue - it.saidAtMillis) > 0f } } }
    val fading = shown.isNotEmpty()
    LaunchedEffect(lines, fading) {
        while (fading) {
            now.longValue = AppClock.now()
            delay(LineAge.TICK_MS)
        }
    }
    val stamp = stampStyle((size.value * STAMP_SCALE).sp)
    val stampWidth = stampWidth(lineStamp(lines.lastOrNull()?.startMs ?: 0), stamp)
    val text = TextStyle(color = p.text, fontSize = size, lineHeight = size * 1.5f)
    val tentativeStyle = SpanStyle(color = p.muted, fontStyle = FontStyle.Italic)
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
        LazyColumn(Modifier.fillMaxSize(), reverseLayout = true) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(m.d(6))) {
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
                    shown.forEachIndexed { i, line ->
                        val fade = Modifier.graphicsLayer { alpha = LineAge.alpha(now.longValue - line.saidAtMillis) }
                        // A meeting names its speaker above each run of lines by one voice.
                        if (line.speaker != null && line.speaker != shown.getOrNull(i - 1)?.speaker) {
                            Text(
                                speakerName(line.speaker, line.speakerNumber),
                                fade.padding(top = if (i == 0) 0.dp else m.d(8)),
                                color = p.muted,
                                fontSize = (size.value * STAMP_SCALE).sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        StampedLine(
                            lineStamp(line.startMs),
                            // Words the next reading may still change are lighter and slanted: not by colour alone.
                            withTentative(line.text, line.tentative, tentativeStyle),
                            stamp,
                            stampWidth,
                            text,
                            fade,
                        )
                    }
                }
            }
        }
    }
}

/** The name of a speaker: the core's number written in the language of the phone, or the name the core gave. */
@Composable
internal fun speakerName(speaker: String, number: Int?): String = number?.let { stringResource(R.string.speaker_label, it) } ?: speaker

/** [text] followed by its [tentative] words in [style]. */
internal fun withTentative(text: String, tentative: String, style: SpanStyle): AnnotatedString {
    val tail = tentative.trim()
    if (tail.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        if (text.isNotEmpty()) append("$text ")
        withStyle(style) { append(tail) }
    }
}

/** The time stamp of a live line is this much of the size of its words. */
private const val STAMP_SCALE = 0.62f
