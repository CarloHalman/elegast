package nl.elegast.app

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.Meta
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.clock
import nl.elegast.core.Elegast
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
import nl.elegast.core.Segment
import nl.elegast.core.StartResult
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext

/**
 * One note: its facts, its tags and its paragraphs. Each paragraph has a small header with the time above the text.
 * [onDraft] tells whether text typed by hand is not saved yet, so the app never drops this screen under a draft.
 */
@Composable
fun NoteScreen(elegast: Elegast, id: String, onBack: () -> Unit, onExport: (List<String>) -> Unit, onDraft: (Boolean) -> Unit = {}) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val note: Note? by remember(id) { elegast.note(id) }.collectAsStateWithLifecycle(null)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var addTags by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var drafts by rememberSaveable { mutableStateOf(emptyMap<Int, String>()) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val current = note
    val summary = current?.summary
    val canEdit = current != null && current.summary.status == NoteStatus.DONE && current.segments.isNotEmpty()
    // Only the paragraphs whose text really differs from the saved one.
    val changes = current?.segments.orEmpty().filter { drafts[it.index].let { draft -> draft != null && draft != it.text } }.associate { it.index to drafts.getValue(it.index) }
    // Until the note has loaded, any typed text counts as a draft.
    val hasDraft = if (current == null) drafts.isNotEmpty() else changes.isNotEmpty()
    LaunchedEffect(hasDraft) { onDraft(hasDraft) }

    fun leaveEdit() {
        editing = false
        drafts = emptyMap()
        saveFailed = false
    }

    fun cancelEdit() {
        if (changes.isEmpty()) leaveEdit() else confirmDiscard = true
    }

    fun saveEdit() {
        if (changes.isEmpty()) return leaveEdit()
        saving = true
        scope.launch {
            // A save that fails keeps the edit open with the typed text, and says so. An error is the same as a false answer.
            val saved = try {
                elegast.editText(id, changes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            saving = false
            if (saved) leaveEdit() else saveFailed = true
        }
    }
    BackHandler(enabled = editing) { cancelEdit() }

    // Recording more into this note: its own recording, whose words come at the end once read.
    val context = LocalContext.current
    val recording by elegast.recordingState.collectAsStateWithLifecycle()
    val addingNow = (recording as? RecordingState.Recording)?.takeIf { it.appendTo == id }
    fun startMore() {
        appendProblem(elegast.startAppend(id))?.let { Toast.makeText(context, context.getString(it), Toast.LENGTH_LONG).show() }
    }
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) startMore() }
    fun recordMore() {
        val missing = microphoneMissing { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (missing) askMicrophone.launch(Manifest.permission.RECORD_AUDIO) else startMore()
    }

    // The player lives as long as the screen, so it plays on while its bar is scrolled away.
    val audioPaths = current?.audioPaths.orEmpty()
    val audioComing = summary != null && audioPaths.isEmpty() && !summary.audioRemoved && summary.status in WAITING
    val player = if (audioPaths.isNotEmpty() || audioComing) rememberNoteAudioPlayer(current?.audioTrack.orEmpty()) else null

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        TopBar(summary?.title?.ifEmpty { null } ?: stringResource(R.string.note_title), if (editing) ({ cancelEdit() }) else onBack) {
            if (editing) {
                IconBtn(Icons.Close, stringResource(R.string.note_cancel_editing), { cancelEdit() })
                IconBtn(Icons.Check, stringResource(R.string.note_save_text), { saveEdit() }, enabled = !saving)
            } else {
                if (summary?.status == NoteStatus.FAILED) IconBtn(Icons.Retry, stringResource(R.string.note_retry_transcription), { elegast.retry(id) })
                if (summary?.status == NoteStatus.DONE) IconBtn(Icons.Mic, stringResource(R.string.note_record_more), { recordMore() }, enabled = recording == RecordingState.Idle)
                if (canEdit) IconBtn(Icons.Edit, stringResource(R.string.note_edit_text), { editing = true })
                Box {
                    IconBtn(Icons.More, stringResource(R.string.note_more_actions), { menu = true }, enabled = summary != null)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.export_title)) },
                            leadingIcon = { Icon(Icons.Share, null, Modifier.size(20.dp)) },
                            onClick = {
                                menu = false
                                onExport(listOf(id))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete)) },
                            leadingIcon = { Icon(Icons.Trash, null, Modifier.size(20.dp)) },
                            onClick = {
                                menu = false
                                confirmDelete = true
                            },
                        )
                    }
                }
            }
        }
        if (current == null || summary == null) return@Column
        val now = remember { System.currentTimeMillis() }
        // The facts scroll with the text, so the keyboard leaves the paragraphs the room. Each paragraph has the same
        // frame inset whether it is read or edited: the frame only shows while editing, and the text never moves.
        val inset = PARAGRAPH_INSET
        val edge = (m.d(16) - inset).coerceAtLeast(0.dp)
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = edge, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy((m.d(16) - PARAGRAPH_PAD).coerceAtLeast(4.dp)),
        ) {
            item(key = "facts") {
                Column(Modifier.fillMaxWidth().padding(horizontal = inset)) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ModeMark(summary.mode)
                        Meta(dayLabel(LocalContext.current, summary.createdAtMillis, summary.utcOffsetSeconds, now, ZoneId.systemDefault()) + " " + timeLabel(summary.createdAtMillis, summary.utcOffsetSeconds))
                        Meta(clock(current.totalDurationMs))
                        // One place for the state and then the language, so the end of the transcription changes one word only.
                        if (summary.status != NoteStatus.DONE) Meta(statusLabel(summary.status)) else summary.language?.let { Meta(languageName(it)) }
                        if (summary.audioRemoved) Meta(stringResource(R.string.note_audio_deleted))
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(bottom = m.d(10)),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        summary.tags.forEach { tag ->
                            Text(tag, Modifier.clip(CircleShape).background(p.surface).padding(horizontal = 10.dp, vertical = 2.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            stringResource(R.string.note_add_tags),
                            Modifier
                                .clip(CircleShape)
                                .border(BorderStroke(1.dp, p.border), CircleShape)
                                .clickable(role = Role.Button) { addTags = !addTags }
                                .padding(horizontal = 10.dp, vertical = 2.dp),
                            color = p.accentText,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (addTags) AddTags(elegast, id, onDone = { addTags = false })
                    // The bar holds its place while the audio of a waiting note is written, so nothing jumps when it can play.
                    player?.let { NoteAudioBar(it, Modifier.padding(bottom = m.d(10))) }
                    if (saveFailed) Text(stringResource(R.string.note_save_failed), Modifier.padding(vertical = 4.dp), color = p.mark2)
                    summary.error?.let { Text(it, Modifier.padding(vertical = 4.dp), color = p.mark2) }
                    if (current.segments.isEmpty()) {
                        Text(
                            stringResource(
                                when (summary.status) {
                                    NoteStatus.DONE -> R.string.note_empty_done
                                    NoteStatus.FAILED -> R.string.note_empty_failed
                                    else -> R.string.note_empty_pending
                                },
                            ),
                            Modifier.padding(vertical = 8.dp),
                            color = p.muted,
                        )
                    }
                }
            }
            items(current.segments, key = { it.index }) { segment ->
                Paragraph(
                    segment,
                    current.totalDurationMs >= 3_600_000L,
                    draft = drafts[segment.index].takeIf { editing } ?: segment.text.takeIf { editing },
                    onDraft = { drafts = drafts + (segment.index to it) },
                )
            }
            if (current.adding && addingNow == null) {
                item(key = "adding") {
                    Text(stringResource(R.string.note_adding_wait), Modifier.padding(horizontal = inset), color = p.muted)
                }
            }
            current.parts.filter { it.status == NoteStatus.FAILED }.forEach { part ->
                item(key = "failed-${part.id}") {
                    Column(Modifier.padding(horizontal = inset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.note_adding_failed, part.error.orEmpty()), color = p.mark2)
                        ElegastButton(stringResource(R.string.note_retry_adding), { elegast.retry(part.id) }, ghost = true, icon = Icons.Retry)
                    }
                }
            }
        }
        addingNow?.let { AddingBar(it.startedAtMillis, onStop = { elegast.stop(withTagStep = false) }) }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.note_discard_title),
            text = stringResource(R.string.note_discard_text),
            confirm = stringResource(R.string.note_discard),
            onConfirm = {
                confirmDiscard = false
                leaveEdit()
            },
            onDismiss = { confirmDiscard = false },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.library_delete_title_one),
            text = stringResource(R.string.note_delete_text),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                confirmDelete = false
                elegast.delete(listOf(id))
                onBack()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Adds tags to a note that is already saved, with the same words as the tag step: typed words and ticked tags. The core
 * keeps the tags the note has and makes a tag of a word that matches none. It sits inline under the tags of the note.
 */
@Composable
private fun AddTags(elegast: Elegast, noteId: String, onDone: () -> Unit) {
    val m = LocalMetrics.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    var typed by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = m.d(16)).padding(bottom = m.d(10)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(typed, { typed = it }, Modifier.fillMaxWidth(), placeholder = stringResource(R.string.note_type_tags))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.forEach { tag ->
                ElegastChip(tag.label, tag.id in picked, { picked = if (tag.id in picked) picked - tag.id else picked + tag.id })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ElegastButton(
                stringResource(R.string.action_add),
                {
                    elegast.finishTagging(noteId, typed, picked)
                    onDone()
                },
                enabled = typed.isNotBlank() || picked.isNotEmpty(),
            )
            ElegastButton(stringResource(R.string.action_cancel), onDone, ghost = true)
        }
    }
}

/** How far the frame of a paragraph lies around its text, the same whether it is read or edited. */
private val PARAGRAPH_INSET = 10.dp
private val PARAGRAPH_PAD = 6.dp

/** The states in which a note still waits for its words. */
private val WAITING = setOf(NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING)

/**
 * A thin header with the time and, when known, the speaker, then the text over the full width. With a [draft] the text
 * is a field instead, and an empty field removes the paragraph when the edit is saved. The field has the font, line
 * height, width and inset of the text it replaces, so the words stay where they were and only a frame appears.
 */
@Composable
private fun Paragraph(segment: Segment, withHours: Boolean, draft: String?, onDraft: (String) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val style = LocalTextStyle.current.copy(lineHeight = 22.sp)
    Column {
        Row(Modifier.padding(horizontal = PARAGRAPH_INSET), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                clock(segment.startMs).let { if (withHours && it.length == 5) "0:$it" else it },
                color = p.muted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )
            segment.speaker?.let { speaker ->
                Row(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(p.surface).padding(horizontal = 8.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Odd and even speakers have different dots, a circle and a rounded square, so two voices differ without the colour.
                    val odd = speaker.takeLastWhile { it.isDigit() }.toIntOrNull()?.let { it % 2 == 1 } ?: true
                    Box(Modifier.size(9.dp).background(if (odd) p.mark1 else p.mark2, if (odd) CircleShape else RoundedCornerShape(2.dp)))
                    Text(speakerLabel(speaker), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Box(Modifier.weight(1f).height(1.dp).background(p.border))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .border(BorderStroke(1.5.dp, if (draft != null) p.border else Color.Transparent), m.partShape)
                .padding(horizontal = PARAGRAPH_INSET, vertical = PARAGRAPH_PAD),
        ) {
            if (draft != null) {
                val placeholder = stringResource(R.string.note_empty_paragraph)
                BasicTextField(
                    value = draft,
                    onValueChange = onDraft,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = style.copy(color = p.text),
                    cursorBrush = SolidColor(p.accentText),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) Text(placeholder, color = p.muted, style = style)
                            inner()
                        }
                    },
                )
            } else {
                Text(segment.text, Modifier.fillMaxWidth(), style = style)
            }
        }
    }
}

/**
 * The bar under the note while more is recorded into it: orange, with a stop square, the words and the time, so it never
 * leans on the colour alone. A tap stops the recording, and its words are added once read.
 */
@Composable
private fun AddingBar(startedAtMillis: Long, onStop: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    var now by remember { mutableLongStateOf(AppClock.now()) }
    LaunchedEffect(startedAtMillis) {
        while (true) {
            now = AppClock.now()
            delay(500)
        }
    }
    val stopLabel = stringResource(R.string.note_stop_adding)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = m.d(16), vertical = 8.dp)
            .clip(m.partShape)
            .background(p.rec)
            .clickable(role = Role.Button, onClickLabel = stopLabel, onClick = onStop)
            .semantics { contentDescription = stopLabel }
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Stop, null, tint = p.onRec, modifier = Modifier.size(22.dp))
        Text(stringResource(R.string.note_adding_now), Modifier.weight(1f), color = p.onRec, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(clock((now - startedAtMillis).coerceAtLeast(0)), color = p.onRec, fontWeight = FontWeight.SemiBold, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), maxLines = 1)
    }
}

/** What to tell the user when the recording into a note did not start, or null when there is nothing to say. */
@StringRes
private fun appendProblem(result: StartResult): Int? = when (result) {
    StartResult.NOT_ALLOWED -> R.string.record_start_failed
    StartResult.STORAGE_FULL -> R.string.record_storage_full
    StartResult.NOT_SUPPORTED -> R.string.record_not_built
    else -> null
}

/** The core names its speakers "Speaker 1", "Speaker 2". The screen shows them in the language of the phone. */
@Composable
private fun speakerLabel(speaker: String): String {
    val number = Regex("^Speaker (\\d+)$").matchEntire(speaker)?.groupValues?.get(1)?.toIntOrNull() ?: return speaker
    return stringResource(R.string.speaker_label, number)
}
