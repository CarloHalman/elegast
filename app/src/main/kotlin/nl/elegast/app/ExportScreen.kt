package nl.elegast.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.ZoneId
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.Meta
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.SettingGroup
import nl.elegast.app.ui.SettingRow
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.clock
import nl.elegast.core.Elegast
import nl.elegast.core.ExportOptions
import nl.elegast.core.ExportSelection
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary

/**
 * What an export holds and where it goes: the notes in scope, a switch for the markdown text and one for the audio, and
 * a button that hands the result to the system share sheet. [noteIds] is one note or a selection, or null for a mass
 * export that has its own date range and filters.
 */
@Composable
fun ExportScreen(elegast: Elegast, noteIds: List<String>?, onBack: () -> Unit, onMessage: (String) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val export = rememberExporter(elegast, onMessage)
    var filter by rememberSaveable(stateSaver = LibraryFilter.Saver) { mutableStateOf(LibraryFilter()) }
    var markdownOn by rememberSaveable { mutableStateOf(true) }
    var audioOn by rememberSaveable { mutableStateOf(true) }
    var dateDialog by rememberSaveable { mutableStateOf(false) }

    val coreFilter: NoteFilter = remember(filter) { filter.toCore() }
    val loaded by remember(noteIds, coreFilter) { elegast.notes("", if (noteIds == null) coreFilter else NoteFilter()) }
        .collectAsStateWithLifecycle<List<NoteSummary>?>(null)
    val inScope = remember(loaded, noteIds) {
        val all = loaded.orEmpty()
        if (noteIds == null) all else all.filter { it.id in noteIds.toSet() }
    }
    val count = inScope.size
    val withAudio = inScope.count { !it.audioRemoved && it.status != NoteStatus.RECORDING }
    val notTranscribed = inScope.count { it.status != NoteStatus.DONE }
    val audioEffective = audioOn && withAudio > 0
    val markdownEffective = markdownOn || !audioEffective
    val ready = loaded != null && count > 0

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar("Export", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(m.d(16)),
        ) {
            Column {
                SectionLabel("Notes")
                when {
                    noteIds == null -> MassScope(elegast, filter, count, loaded != null, { filter = it }, { dateDialog = true })
                    noteIds.size == 1 -> OneNote(inScope.firstOrNull())
                    else -> SettingGroup {
                        SettingRow(
                            "${noteCount(noteIds.size)} selected",
                            subtitle = selectionPreview(inScope, noteIds.size),
                            last = true,
                        ) {
                            Text(
                                "Change",
                                Modifier.clickable(role = Role.Button, onClick = onBack).padding(8.dp),
                                color = p.accentText,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            Column {
                SectionLabel("Include")
                SettingGroup {
                    SettingRow(
                        "Text (Markdown)",
                        subtitle = if (count == 1) "One .md file" else "One .md file per note",
                    ) {
                        Switch(
                            checked = markdownEffective,
                            onCheckedChange = { markdownOn = it },
                            enabled = audioEffective,
                            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                        )
                    }
                    SettingRow("Audio", subtitle = audioSummary(count, withAudio), last = true) {
                        Switch(
                            checked = audioEffective,
                            onCheckedChange = { audioOn = it },
                            enabled = withAudio > 0 && (!audioEffective || markdownEffective),
                            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                        )
                    }
                }
                Text(
                    "At least one of the two stays on.",
                    Modifier.padding(top = 6.dp),
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (audioEffective) {
                    Text(
                        "With audio the export is one zip file.",
                        Modifier.padding(top = 2.dp),
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (notTranscribed > 0) {
                    Text(
                        (if (notTranscribed == 1) "1 note is not transcribed yet" else "$notTranscribed notes are not transcribed yet") + ". They are marked in the file.",
                        Modifier.padding(top = 2.dp),
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(p.bg)) {
            Divider()
            Column(Modifier.padding(horizontal = m.d(16)).padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        loaded == null -> "Counting notes"
                        count == 0 -> "No notes to export"
                        else -> noteCount(count)
                    },
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                ElegastButton(
                    when {
                        count == 1 && noteIds?.size == 1 -> "Export this note"
                        count >= 1 -> "Export ${noteCount(count)}"
                        else -> "Export"
                    },
                    onClick = {
                        val selection = when {
                            noteIds != null -> ExportSelection.Notes(noteIds)
                            filter.activeCount == 0 -> ExportSelection.Everything
                            else -> ExportSelection.Matching(coreFilter)
                        }
                        export(selection, ExportOptions(markdown = markdownEffective, audio = audioEffective))
                    },
                    Modifier.fillMaxWidth(),
                    enabled = ready,
                    icon = Icons.Share,
                )
            }
        }
    }

    if (dateDialog) {
        DateRangeDialog(
            from = filter.from,
            to = filter.to,
            onApply = { from, to ->
                val (a, b) = orderedRange(from, to)
                filter = filter.copy(from = a, to = b)
                dateDialog = false
            },
            onDismiss = { dateDialog = false },
        )
    }
}

private fun audioSummary(count: Int, withAudio: Int): String = when {
    count == 0 -> "No notes"
    withAudio == 0 -> if (count == 1) "No audio is kept for this note" else "No audio is kept for these notes"
    count == 1 -> "This note has audio"
    else -> "$withAudio of $count have audio"
}

private fun selectionPreview(notes: List<NoteSummary>, total: Int): String? {
    val titles = notes.take(3).map { listTitle(it.title, it.status) }
    if (titles.isEmpty()) return null
    val more = total - titles.size
    return titles.joinToString(", ") + if (more > 0) " and $more more" else ""
}

@Composable
private fun OneNote(note: NoteSummary?) {
    val m = LocalMetrics.current
    SettingGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = m.d(12)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (note == null) {
                Meta("Loading")
            } else {
                Text(listTitle(note.title, note.status), fontWeight = FontWeight.SemiBold)
                val now = remember { System.currentTimeMillis() }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ModeMark(note.mode)
                    Meta(dayLabel(note.createdAtMillis, note.utcOffsetSeconds, now, ZoneId.systemDefault()) + " " + timeLabel(note.createdAtMillis, note.utcOffsetSeconds))
                    Meta(clock(note.durationMs))
                }
            }
        }
    }
}

/** The date range and filters of a mass export, with the number of notes that match. */
@Composable
private fun MassScope(
    elegast: Elegast,
    filter: LibraryFilter,
    count: Int,
    loaded: Boolean,
    onChange: (LibraryFilter) -> Unit,
    onDate: () -> Unit,
) {
    val p = LocalPalette.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val languages by remember { elegast.languages() }.collectAsStateWithLifecycle(emptyList())
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Date range", color = p.muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DateBox(filter.from, onDate, Modifier.weight(1f))
                Text("to", color = p.muted)
                DateBox(filter.to, onDate, Modifier.weight(1f))
            }
        }
        if (tags.isNotEmpty()) {
            ChipRow("Tags") {
                tags.forEach { tag ->
                    ElegastChip(tag.label, tag.id in filter.tagIds, {
                        onChange(filter.copy(tagIds = if (tag.id in filter.tagIds) filter.tagIds - tag.id else filter.tagIds + tag.id))
                    })
                }
            }
        }
        ChipRow("Mode") {
            NoteMode.entries.forEach { mode ->
                ElegastChip(mode.label(), mode in filter.modes, {
                    onChange(filter.copy(modes = if (mode in filter.modes) filter.modes - mode else filter.modes + mode))
                })
            }
        }
        if (languages.isNotEmpty()) {
            ChipRow("Language") {
                languages.forEach { code ->
                    ElegastChip(languageName(code), code in filter.languages, {
                        onChange(filter.copy(languages = if (code in filter.languages) filter.languages - code else filter.languages + code))
                    })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(18.dp))
            Text(if (loaded) noteCount(count) + " match" + if (count == 1) "es" else "" else "Counting notes", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ChipRow(label: String, chips: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = p.muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
    }
}

@Composable
private fun DateBox(date: LocalDate?, onClick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Row(
        modifier
            .clip(m.partShape)
            .border(BorderStroke(1.5.dp, p.border), m.partShape)
            .clickable(role = Role.Button, onClickLabel = "Pick the dates", onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Calendar, null, tint = p.muted, modifier = Modifier.size(18.dp))
        Text(filterDate(date), fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
