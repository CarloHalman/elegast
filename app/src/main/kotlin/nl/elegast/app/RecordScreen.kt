package nl.elegast.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.HerbFog
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.LocalAppearance
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.WaveStyle
import nl.elegast.app.ui.clock
import nl.elegast.app.ui.ellipsis
import nl.elegast.app.ui.touchTarget
import nl.elegast.core.Elegast
import nl.elegast.core.ModelState
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

/** Starts a note of [mode] and tells the user why when it did not start. A missing microphone permission is left to the caller. */
fun startNote(context: Context, elegast: Elegast, mode: NoteMode): StartResult {
    val result = elegast.start(mode)
    startProblem(result)?.let { Toast.makeText(context, context.getString(it), Toast.LENGTH_LONG).show() }
    return result
}

/** What to tell the user when a note did not start, or null when there is nothing to say. */
@StringRes
internal fun startProblem(result: StartResult): Int? = when (result) {
    StartResult.NOT_ALLOWED -> R.string.record_start_failed
    StartResult.STORAGE_FULL -> R.string.record_storage_full
    else -> null
}

/** True while the microphone permission is missing. It is the only permission a note asks for at run time. */
fun microphoneMissing(granted: (String) -> Boolean): Boolean = !granted(Manifest.permission.RECORD_AUDIO)

/** Runs [start] at once when the microphone permission is held, else calls [askPermission] first. */
fun startOrAsk(context: Context, askPermission: () -> Unit, start: () -> Unit) {
    if (microphoneMissing { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) askPermission() else start()
}

/**
 * Starts or stops a note of [mode]. Without the microphone permission it asks for it, and the note starts once it is
 * granted. Stopping opens the tag step, except for a quick note.
 * A second tap right after the first does nothing, and then the toggle gives false.
 */
@Composable
fun rememberRecordToggle(elegast: Elegast, mode: NoteMode = NoteMode.NOTE): (Boolean) -> Boolean {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startNote(context, elegast, mode)
    }
    val guard = remember { TapGuard() }
    return remember(elegast, mode) {
        toggle@{ recording: Boolean ->
            if (!guard.accept(SystemClock.uptimeMillis())) return@toggle false
            if (recording) {
                elegast.stop(withTagStep = true)
            } else {
                startOrAsk(context, { ask.launch(Manifest.permission.RECORD_AUDIO) }) { startNote(context, elegast, mode) }
            }
            true
        }
    }
}

/**
 * The main screen: the live words at the top, a small waveform with the timer, and the record button at the bottom.
 * While a note waits for its tags the tag step takes the place of the middle part and the button stays where it is.
 */
@Composable
fun RecordScreen(elegast: Elegast, onLibrary: () -> Unit, onSettings: () -> Unit, onOpenNote: (String) -> Unit = {}, onModels: () -> Unit = onSettings) {
    val recording by elegast.recordingState.collectAsStateWithLifecycle()
    val prompt by elegast.tagPrompt.collectAsStateWithLifecycle()
    val modes = rememberRecordModes(elegast)
    val mode = modes.mode
    val step = prompt

    Box(Modifier.fillMaxSize()) {
        HerbFog(Modifier.fillMaxSize(), strength = if (recording is RecordingState.Recording) 0.55f else if (step != null) 0.7f else 1f)
        if (step != null) {
            // The note id keys the step, so every new note starts with an empty step.
            androidx.compose.runtime.key(step) { TagStepScreen(elegast, step, recording, mode, modes::toggle, modes::pick) }
        } else {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LastNoteLink(elegast, onOpenNote, Modifier.weight(1f))
                    IconBtn(Icons.Sliders, stringResource(R.string.record_settings), onSettings)
                }
                TagSaveFailureNotice(elegast, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                LiveTranscript(elegast, recording, Modifier.weight(1f), onModels)
                Meter(elegast, recording)
                RecordSplitButton(recording, mode, { val _ = modes.toggle(it) }, { val _ = modes.pick(it) }, lifted = false)
                LibraryShelf(onLibrary)
            }
        }
    }
}

/**
 * A link to the note made last or opened last, at the left of the top bar. It stays after the transcript has faded. Without a
 * note it is empty, and the bar keeps its height either way.
 */
@Composable
private fun LastNoteLink(elegast: Elegast, onOpen: (String) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val opened = remember(context) { RecordPrefs(context) }
    val openedId = opened.openedId
    // Only the newest note and the one opened, not the whole list, so a change to any note costs little here.
    val notes by remember(elegast, openedId) { elegast.latestNotes(openedId) }.collectAsStateWithLifecycle(emptyList())
    val note = lastNote(notes, openedId, opened.openedAtMillis)
    Box(modifier.heightIn(min = TOUCH_TARGET), contentAlignment = Alignment.CenterStart) {
        if (note != null) {
            Row(
                Modifier
                    .heightIn(min = TOUCH_TARGET)
                    .clip(m.partShape)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.record_open_last)) { onOpen(note.id) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.record_last_note, note.title.ifBlank { stringResource(R.string.record_untitled) }), color = p.accentText, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.ChevronRight, null, tint = p.accentText, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * The library button as the shelf at the bottom of the screen: a bar over the full width and down to the bottom edge, with the
 * navigation bar below it, drawn as part of the bottom section. The record button sits above it.
 */
@Composable
private fun LibraryShelf(onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.surface).navigationBarsPadding().testTag("library-shelf")) {
        Divider()
        Row(
            Modifier
                .fillMaxWidth()
                .height(SHELF_HEIGHT - 1.dp)
                .clickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Library, null, tint = p.text, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.record_library), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** What the empty record screen says about the speech model, or null when it is ready. */
@StringRes
internal fun modelHint(model: ModelState): Int? = when (model) {
    is ModelState.Ready -> null
    is ModelState.Downloading, is ModelState.Unpacking -> R.string.hint_model_downloading
    is ModelState.Failed -> R.string.hint_model_failed
    else -> R.string.hint_model_missing
}

@Composable
private fun LiveTranscript(elegast: Elegast, recording: RecordingState, modifier: Modifier, onModels: () -> Unit) {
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

/**
 * The waveform with the timer under it, centred. It keeps its height whether or not a note is recorded, so nothing moves. The sound level
 * is read 20 times a second, and the newest levels make the bars.
 */
@Composable
private fun Meter(elegast: Elegast, state: RecordingState) {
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

/** The record button and the meter above it are 396 dp wide with 24 dp at the sides, or as wide as the screen allows. */
private fun Modifier.recordWidth(): Modifier =
    fillMaxWidth().padding(horizontal = RECORD_SIDE_MARGIN).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 396.dp).fillMaxWidth()

/** The space left and right of the record button and the voice bar. */
private val RECORD_SIDE_MARGIN = 24.dp

/** The height of the library shelf, its top line included. */
private val SHELF_HEIGHT = 56.dp

/** The space between the record button and what is below it. */
private val RECORD_BOTTOM_MARGIN = 16.dp

/** Splits the live transcript into paragraphs. */
private val PARAGRAPH_BREAK = Regex("\\n\\s*\\n|\\n")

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

/**
 * The record button, 396 by 77 dp with 24 dp at the sides, as wide as the screen allows. With [lifted] it is as high above the
 * bottom edge as on the record screen, where the library shelf is below it. The big part starts a note of [mode], the default
 * action of the settings, and stops it again. The arrow part opens a menu with the other modes: a mode chosen there is passed
 * to [onPick], which starts it. The button has the same size in every state. A mode that is not built yet is listed but cannot
 * be chosen.
 */
@Composable
fun RecordSplitButton(state: RecordingState, mode: NoteMode, onToggle: (Boolean) -> Unit, onPick: (NoteMode) -> Unit, modifier: Modifier = Modifier, lifted: Boolean = true) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val recording = state != RecordingState.Idle
    val fill = if (recording) p.rec else p.accent
    val on = if (recording) p.onRec else p.onAccent
    val soft = min(m.button, 20.dp)
    var menu by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().padding(top = 12.dp, bottom = if (lifted) RECORD_BOTTOM_MARGIN + SHELF_HEIGHT else RECORD_BOTTOM_MARGIN)) {
        Row(Modifier.recordWidth().height(77.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = soft, bottomStart = soft))
                    .background(fill)
                    .clickable(role = Role.Button, onClickLabel = stringResource(if (recording) R.string.record_stop_recording else R.string.record_a_note)) { onToggle(recording) },
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (recording) Icons.Stop else Icons.Mic, null, tint = on, modifier = Modifier.size(26.dp).testTag("record button icon"))
                // Both labels are laid out and the other one is hidden, so the icon stays where it is when the label changes.
                Box {
                    val labels = listOf(stringResource(mode.buttonLabel()), stringResource(R.string.action_stop))
                    val shown = if (recording) labels[1] else labels[0]
                    labels.forEach { label ->
                        Text(
                            label,
                            if (label == shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics { },
                            color = on,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = ellipsis,
                        )
                    }
                }
            }
            Box(
                Modifier
                    .width(58.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topEnd = soft, bottomEnd = soft))
                    .background(fill)
                    .clickable(enabled = !recording, role = Role.Button, onClickLabel = stringResource(R.string.record_more_types)) { menu = true },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.align(Alignment.CenterStart).padding(vertical = 16.dp).fillMaxHeight().width(1.5.dp).background(on.copy(alpha = 0.5f)))
                Icon(Icons.ChevronUp, stringResource(R.string.record_more_types), tint = on.copy(alpha = if (recording) 0.45f else 1f), modifier = Modifier.size(22.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.width(260.dp)) {
                    NoteMode.entries.filter { it != mode }.forEach { entry ->
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(entry.buttonLabel()), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            },
                            modifier = Modifier.heightIn(min = 56.dp),
                            leadingIcon = { ModeDot(entry, 12.dp) },
                            onClick = {
                                menu = false
                                onPick(entry)
                            },
                        )
                    }
                }
            }
        }
    }
}
