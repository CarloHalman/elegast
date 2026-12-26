package nl.elegast.app

import android.Manifest
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult

/**
 * What one tag step holds and does, for the full screen step and for the card over the home screen: the typed words, the
 * ticked tags, the spoken clip, the seconds left and the save. It closes by itself after 5 seconds without a touch, and
 * then saves whatever was typed or ticked.
 */
@Stable
internal class TagStepState(
    val session: TagStepSession,
    val clip: TagClip,
    private val elegast: Elegast,
    private val noteId: String,
    private val secondsLeftState: State<Int>,
    private val messageState: MutableState<String?>,
    private val toggle: () -> Unit,
) {
    val secondsLeft: Int get() = secondsLeftState.value
    val speaking: Speaking get() = clip.speaking
    var message: String? by messageState

    /** Saves once. The core finishes the save, so closing the screen cannot cut it short. */
    fun save() {
        val result = session.take() ?: return
        elegast.finishTagging(noteId, result.typed, result.pickedTagIds)
    }

    /**
     * Starting the next note closes the step. What was entered is saved on the side, so it is never dropped,
     * and the note starts at once while the step is still visible.
     */
    fun saveEntered() {
        val result = session.take()
        if (result != null && !result.isEmpty) elegast.finishTagging(noteId, result.typed, result.pickedTagIds)
    }

    fun toggleSpeaking() = toggle()
}

/** Any touch on the step keeps it open, so a touch restarts the countdown. */
internal fun Modifier.keepsTagStepOpen(session: TagStepSession): Modifier = pointerInput(session) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial)
            session.touch(AppClock.now())
        }
    }
}

@Composable
internal fun rememberTagStep(elegast: Elegast, noteId: String): TagStepState {
    val session = rememberSaveable(saver = TagStepSession.Saver) { TagStepSession(AppClock.now()) }
    val activity = LocalContext.current as? Activity
    val secondsLeft = remember { mutableIntStateOf(TagStepSession.AUTO_CLOSE_MS.toInt() / 1000) }
    val clip = rememberTagClip(noteId)
    val message = remember { mutableStateOf<String?>(null) }

    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        message.value = if (granted) null else "The microphone permission is missing"
    }
    val state = remember(session, clip, elegast, noteId) {
        TagStepState(session, clip, elegast, noteId, secondsLeft, message) {
            session.touch(AppClock.now())
            when (clip.speaking) {
                Speaking.IDLE -> when (clip.start()) {
                    StartResult.STARTED -> Unit
                    StartResult.NEEDS_MICROPHONE_PERMISSION -> askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                    else -> message.value = "The microphone could not start"
                }
                Speaking.RECORDING -> clip.stop()
                Speaking.READING -> Unit
            }
        }
    }

    // The screen can be removed from outside, for example when a new note starts. Whatever was entered is still saved.
    // A rotation or theme switch rebuilds the screen with the same session and clip, so nothing is saved or dropped then.
    DisposableEffect(Unit) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                clip.close()
                val result = session.take()
                if (result != null && !result.isEmpty) elegast.finishTagging(noteId, result.typed, result.pickedTagIds)
            }
        }
    }

    LaunchedEffect(clip.result) {
        clip.takeResult()?.let {
            session.addWords(it.words, AppClock.now())
            message.value = it.error
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = AppClock.now()
            // Speaking keeps the step open.
            if (clip.speaking != Speaking.IDLE) session.touch(now)
            secondsLeft.intValue = session.secondsLeft(now)
            if (session.isExpired(now)) {
                state.save()
                break
            }
            delay(100)
        }
    }

    BackHandler { state.save() }
    return state
}

/**
 * The full screen tag step after a note: a two line text input with a mic next to it, a list of the tags with none
 * ticked, the OK button and the record button at the bottom. The record button starts the next note and saves what was
 * entered first.
 */
@Composable
fun TagStepScreen(
    elegast: Elegast,
    noteId: String,
    recording: RecordingState,
    mode: NoteMode,
    onRecordToggle: (Boolean) -> Boolean,
    onPick: (NoteMode) -> Boolean,
) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val step = rememberTagStep(elegast, noteId)
    val session = step.session
    val speaking = step.speaking
    val secondsLeft = step.secondsLeft
    val message = step.message

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .keepsTagStepOpen(session),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16), vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Add tags", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Closes in $secondsLeft s", color = p.muted, style = MaterialTheme.typography.bodySmall)
                Countdown(secondsLeft / (TagStepSession.AUTO_CLOSE_MS / 1000f))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Field(
                session.typed,
                { session.type(it, AppClock.now()) },
                Modifier.weight(1f),
                placeholder = "Type or speak tags",
                singleLine = false,
                minLines = 2,
                maxLines = 2,
            )
            MicButton(speaking, step::toggleSpeaking)
        }
        message?.let { Text(it, Modifier.padding(horizontal = m.d(16), vertical = 4.dp), color = p.mark2, style = MaterialTheme.typography.bodySmall) }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = m.d(16), end = m.d(16), top = 10.dp)
                .clip(m.boxShape)
                .border(BorderStroke(1.dp, p.border), m.boxShape)
                .background(p.bg.copy(alpha = 0.82f)),
        ) {
            if (tags.isEmpty()) {
                Text("No tags yet. A word you type here becomes a tag.", Modifier.padding(14.dp), color = p.muted)
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(tags, key = { it.id }) { tag ->
                    val on = tag.id in session.picked
                    Column {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Checkbox) { session.toggle(tag.id, AppClock.now()) }
                                .padding(horizontal = 12.dp, vertical = m.d(9)),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tag.label, fontWeight = FontWeight.SemiBold)
                                Text(noteCount(tag.noteCount), color = p.muted, style = MaterialTheme.typography.bodySmall)
                            }
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(m.partShape)
                                    .background(if (on) p.accent else p.bg.copy(alpha = 0f))
                                    .border(BorderStroke(2.dp, if (on) p.accent else p.muted), m.partShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (on) Icon(Icons.Check, "Selected", tint = p.onAccent, modifier = Modifier.size(16.dp))
                            }
                        }
                        Divider()
                    }
                }
            }
        }
        ElegastButton(
            "OK",
            { step.save() },
            Modifier.fillMaxWidth().padding(start = m.d(16), end = m.d(16), top = 10.dp),
            enabled = speaking == Speaking.IDLE,
        )
        RecordSplitButton(recording, mode, { recording -> if (onRecordToggle(recording)) step.saveEntered() }, { picked -> if (onPick(picked)) step.saveEntered() })
    }
}

@Composable
internal fun MicButton(speaking: Speaking, onClick: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val active = speaking == Speaking.RECORDING
    Box(
        Modifier
            .size(48.dp)
            .clip(m.partShape)
            .background(if (active) p.rec else p.bg.copy(alpha = 0f))
            .border(BorderStroke(1.5.dp, if (active) p.rec else p.accent), m.partShape)
            .clickable(enabled = speaking != Speaking.READING, role = Role.Button, onClickLabel = if (active) "Stop dictating tags" else "Dictate tags", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (active) Icons.Stop else Icons.Mic,
            if (active) "Stop dictating tags" else "Dictate tags",
            tint = if (active) p.onRec else p.accentText,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** A ring that empties while the step waits. */
@Composable
internal fun Countdown(fraction: Float) {
    val p = LocalPalette.current
    Canvas(Modifier.size(26.dp)) {
        val stroke = 3.dp.toPx()
        val inset = stroke / 2
        val arc = Size(size.width - stroke, size.height - stroke)
        drawArc(p.surface, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
        drawArc(p.accent, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Butt))
    }
}
