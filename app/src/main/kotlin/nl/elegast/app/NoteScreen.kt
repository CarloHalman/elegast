package nl.elegast.app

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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import nl.elegast.core.Segment

/** One note: its facts, its tags and its paragraphs. Each paragraph has a small header with the time above the text. */
@Composable
fun NoteScreen(elegast: Elegast, id: String, onBack: () -> Unit, onExport: (List<String>) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val note: Note? by remember(id) { elegast.note(id) }.collectAsStateWithLifecycle(null)
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var addTags by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val current = note
    val summary = current?.summary

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(summary?.title?.ifEmpty { null } ?: "Note", onBack) {
            if (summary?.status == NoteStatus.FAILED) IconBtn(Icons.Retry, "Try the transcription again", { elegast.retry(id) })
            Box {
                IconBtn(Icons.More, "More actions", { menu = true }, enabled = summary != null)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Export") },
                        leadingIcon = { Icon(Icons.Share, null, Modifier.size(20.dp)) },
                        onClick = {
                            menu = false
                            onExport(listOf(id))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Trash, null, Modifier.size(20.dp)) },
                        onClick = {
                            menu = false
                            confirmDelete = true
                        },
                    )
                }
            }
        }
        if (current == null || summary == null) return@Column
        val now = remember { System.currentTimeMillis() }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16)).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ModeMark(summary.mode)
            Meta(dayLabel(summary.createdAtMillis, summary.utcOffsetSeconds, now, ZoneId.systemDefault()) + " " + timeLabel(summary.createdAtMillis, summary.utcOffsetSeconds))
            Meta(clock(summary.durationMs))
            summary.language?.let { Meta(languageName(it)) }
            if (summary.status != NoteStatus.DONE) Meta(statusLabel(summary.status))
            if (summary.audioRemoved) Meta("audio deleted")
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16)).padding(bottom = m.d(10)),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            summary.tags.forEach { tag ->
                Text(tag, Modifier.clip(CircleShape).background(p.surface).padding(horizontal = 10.dp, vertical = 2.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "Add tags",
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
        summary.audioPath?.takeIf { !summary.audioRemoved }?.let { NoteAudioBar(it, Modifier.padding(horizontal = m.d(16)).padding(bottom = m.d(10))) }
        summary.error?.let { Text(it, Modifier.padding(horizontal = m.d(16), vertical = 4.dp), color = p.mark2) }
        if (current.segments.isEmpty()) {
            Text(
                when (summary.status) {
                    NoteStatus.DONE -> "No words were heard in this note."
                    NoteStatus.FAILED -> "This note could not be transcribed. The recording is kept. Use the retry button."
                    else -> "The words will appear here when the transcription is done."
                },
                Modifier.padding(horizontal = m.d(16), vertical = 8.dp),
                color = p.muted,
            )
        }
        LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = m.d(16), vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(m.d(16))) {
            items(current.segments, key = { it.index }) { segment -> Paragraph(segment, summary.durationMs >= 3_600_000L) }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete this note?",
            text = "The text, the tags and the audio of this note are deleted. This cannot be undone.",
            confirm = "Delete",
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
        Field(typed, { typed = it }, Modifier.fillMaxWidth(), placeholder = "Type tags")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.forEach { tag ->
                ElegastChip(tag.label, tag.id in picked, { picked = if (tag.id in picked) picked - tag.id else picked + tag.id })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ElegastButton(
                "Add",
                {
                    elegast.finishTagging(noteId, typed, picked)
                    onDone()
                },
                enabled = typed.isNotBlank() || picked.isNotEmpty(),
            )
            ElegastButton("Cancel", onDone, ghost = true)
        }
    }
}

/** A thin header with the time and, when known, the speaker, then the text over the full width. */
@Composable
private fun Paragraph(segment: Segment, withHours: Boolean) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Box(Modifier.size(9.dp).background(p.mark1, CircleShape))
                    Text(speaker, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Box(Modifier.weight(1f).height(1.dp).background(p.border))
        }
        Text(segment.text, Modifier.fillMaxWidth(), lineHeight = 22.sp)
    }
}
