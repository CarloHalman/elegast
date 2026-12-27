package nl.elegast.app

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.Meta
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.touchTarget
import nl.elegast.app.ui.clock
import nl.elegast.core.Elegast
import nl.elegast.core.Note
import nl.elegast.core.NoteStatus
import nl.elegast.core.RecordingState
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
    // Null until the first answer: then the note is loading, and an answer of null means it is not there.
    val answer: NoteAnswer? by remember(id) { elegast.note(id).map { NoteAnswer(it) } }.collectAsStateWithLifecycle(null)
    val note: Note? = answer?.note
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
        startProblem(elegast.startAppend(id))?.let { Toast.makeText(context, context.getString(it), Toast.LENGTH_LONG).show() }
    }
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) startMore() }
    fun recordMore() = startOrAsk(context, { askMicrophone.launch(Manifest.permission.RECORD_AUDIO) }, ::startMore)

    // The player lives as long as the screen, so it plays on while its bar is scrolled away.
    val audioPaths = current?.audioPaths.orEmpty()
    val audioComing = summary != null && audioPaths.isEmpty() && !summary.audioRemoved && summary.status in WAITING
    val player = if (audioPaths.isNotEmpty() || audioComing) rememberNoteAudioPlayer(id, current?.audioTrack.orEmpty()) else null

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        TopBar(summary?.title?.ifEmpty { if (summary.status == NoteStatus.DONE) stringResource(R.string.title_no_speech) else null } ?: stringResource(R.string.note_title), if (editing) ({ cancelEdit() }) else onBack) {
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
        if (current == null || summary == null) {
            Text(stringResource(if (answer == null) R.string.common_loading else R.string.note_not_found), Modifier.padding(m.d(16)), color = p.muted)
            return@Column
        }
        val now = remember { AppClock.now() }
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
                        Meta(dayTimeLabel(LocalContext.current, summary.createdAtMillis, summary.utcOffsetSeconds, now))
                        Meta(clock(current.totalDurationMs))
                        // One place for the state and then the language, so the end of the transcription changes one word only.
                        if (summary.status != NoteStatus.DONE) Meta(statusLabel(summary.status)) else summary.language?.let { Meta(languageName(LocalContext.current, it)) }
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
                                .clickable(role = Role.Button) { addTags = !addTags }
                                .touchTarget()
                                .clip(CircleShape)
                                .border(BorderStroke(1.dp, p.border), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 2.dp),
                            color = p.accentText,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (addTags) AddTags(elegast, id, onDone = { addTags = false })
                    // The tag step of the add panel closes at once, so a save that fails shows here, where it was made.
                    TagSaveFailureNotice(elegast, Modifier.padding(bottom = m.d(10)), hide = { it.noteId != id })
                    // The bar holds its place while the audio of a waiting note is written, so nothing jumps when it can play.
                    player?.let { NoteAudioBar(it, Modifier.padding(bottom = m.d(10))) }
                    if (saveFailed) Text(stringResource(R.string.note_save_failed), Modifier.padding(vertical = 4.dp), color = p.mark2)
                    if (summary.error != null || summary.errorReason != null) Text(failureText(LocalContext.current, summary.errorReason, count = summary.errorCount), Modifier.padding(vertical = 4.dp), color = p.mark2)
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
                        Text(stringResource(R.string.note_adding_failed, failureText(LocalContext.current, part.errorReason, count = part.errorCount)), color = p.mark2)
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

/** What the core answered about a note: [note] is null when there is no such note. */
private class NoteAnswer(val note: Note?)
