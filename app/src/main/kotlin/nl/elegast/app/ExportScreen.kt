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
import nl.elegast.app.ui.ellipsis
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
import nl.elegast.core.Tag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.alpha
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalContext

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
    // One note is known before the list loads, so the texts of the include section do not change when it arrives.
    val single = if (noteIds != null) noteIds.size == 1 else count == 1

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(stringResource(R.string.export_title), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(m.d(16)),
        ) {
            Column {
                SectionLabel(stringResource(R.string.export_notes))
                when {
                    noteIds == null -> MassScope(elegast, filter, count, loaded != null, { filter = it }, { dateDialog = true })
                    noteIds.size == 1 -> OneNote(inScope.firstOrNull())
                    else -> SettingGroup {
                        SettingRow(
                            stringResource(R.string.export_selected, noteCount(LocalContext.current, noteIds.size)),
                            subtitle = selectionPreview(inScope, noteIds.size),
                            last = true,
                        ) {
                            Text(
                                stringResource(R.string.export_change),
                                Modifier.clickable(role = Role.Button, onClick = onBack).padding(8.dp),
                                color = p.accentText,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            Column {
                SectionLabel(stringResource(R.string.export_include))
                SettingGroup {
                    SettingRow(
                        stringResource(R.string.export_text_markdown),
                        subtitle = stringResource(if (single) R.string.export_one_md else R.string.export_one_md_each),
                    ) {
                        Switch(
                            checked = markdownEffective,
                            onCheckedChange = { markdownOn = it },
                            enabled = audioEffective,
                            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                        )
                    }
                    SettingRow(stringResource(R.string.export_audio), subtitle = audioSummary(count, withAudio, loaded != null && (noteIds == null || count > 0), noteIds?.size == 1), last = true) {
                        Switch(
                            checked = audioEffective,
                            onCheckedChange = { audioOn = it },
                            enabled = withAudio > 0 && (!audioEffective || markdownEffective),
                            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = p.onAccent),
                        )
                    }
                }
                Text(
                    stringResource(R.string.export_one_stays_on),
                    Modifier.padding(top = 6.dp),
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (audioEffective) {
                    Text(
                        stringResource(R.string.export_zip),
                        Modifier.padding(top = 2.dp),
                        color = p.muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (notTranscribed > 0) {
                    Text(
                        pluralStringResource(R.plurals.export_not_transcribed, notTranscribed, notTranscribed),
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
                        loaded == null -> stringResource(R.string.export_counting)
                        count == 0 -> stringResource(R.string.export_none)
                        else -> noteCount(LocalContext.current, count)
                    },
                    color = p.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                ElegastButton(
                    when {
                        count == 1 && noteIds?.size == 1 -> stringResource(R.string.export_this_note)
                        count >= 1 -> stringResource(R.string.export_n, noteCount(LocalContext.current, count))
                        else -> stringResource(R.string.export_title)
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

@Composable
private fun audioSummary(count: Int, withAudio: Int, loaded: Boolean, singleNote: Boolean): String = when {
    // Before the notes are known the line says what is most likely, or holds its place with a blank.
    !loaded -> if (singleNote) stringResource(R.string.export_has_audio) else " "
    count == 0 -> stringResource(R.string.export_no_notes)
    withAudio == 0 -> stringResource(if (count == 1) R.string.export_no_audio_one else R.string.export_no_audio_many)
    count == 1 -> stringResource(R.string.export_has_audio)
    else -> stringResource(R.string.export_audio_of, withAudio, count)
}

@Composable
private fun selectionPreview(notes: List<NoteSummary>, total: Int): String? {
    val context = LocalContext.current
    val titles = notes.take(3).map { listTitle(context, it.title, it.status) }
    if (titles.isEmpty()) return null
    val more = total - titles.size
    return titles.joinToString(", ") + if (more > 0) stringResource(R.string.export_and_more, more) else ""
}

@Composable
private fun OneNote(note: NoteSummary?) {
    val m = LocalMetrics.current
    SettingGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = m.d(12)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The same two lines stand before and after the note is known, so the include section does not drop.
            if (note == null) Text(stringResource(R.string.export_loading), color = LocalPalette.current.muted, fontWeight = FontWeight.SemiBold)
            else Text(listTitle(LocalContext.current, note.title, note.status), fontWeight = FontWeight.SemiBold)
            val now = remember { System.currentTimeMillis() }
            Row(Modifier.alpha(if (note == null) 0f else 1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeMark(note?.mode ?: NoteMode.QUICK)
                Meta(note?.let { dayLabel(LocalContext.current, it.createdAtMillis, it.utcOffsetSeconds, now, ZoneId.systemDefault()) + " " + timeLabel(it.createdAtMillis, it.utcOffsetSeconds) } ?: " ")
                Meta(clock(note?.durationMs ?: 0L))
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
    // Null until loaded: each row below holds its place from the first frame, so nothing is pushed down when the lists arrive.
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle<List<Tag>?>(null)
    val languages by remember { elegast.languages() }.collectAsStateWithLifecycle<List<String>?>(null)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.export_date_range), color = p.muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DateBox(filter.from, onDate, Modifier.weight(1f))
                Text(stringResource(R.string.export_to), color = p.muted)
                DateBox(filter.to, onDate, Modifier.weight(1f))
            }
        }
        ChipRow(stringResource(R.string.export_tags), if (tags?.isEmpty() == true) stringResource(R.string.filter_no_tags) else null) {
            tags.orEmpty().forEach { tag ->
                ElegastChip(tag.label, tag.id in filter.tagIds, {
                    onChange(filter.copy(tagIds = if (tag.id in filter.tagIds) filter.tagIds - tag.id else filter.tagIds + tag.id))
                })
            }
        }
        ChipRow(stringResource(R.string.export_mode), null) {
            NoteMode.entries.forEach { mode ->
                ElegastChip(stringResource(mode.label()), mode in filter.modes, {
                    onChange(filter.copy(modes = if (mode in filter.modes) filter.modes - mode else filter.modes + mode))
                })
            }
        }
        ChipRow(stringResource(R.string.export_language), if (languages?.isEmpty() == true) stringResource(R.string.export_no_languages) else null) {
            languages.orEmpty().forEach { code ->
                ElegastChip(languageName(code), code in filter.languages, {
                    onChange(filter.copy(languages = if (code in filter.languages) filter.languages - code else filter.languages + code))
                })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Check, null, tint = p.accentText, modifier = Modifier.size(18.dp))
            Text(if (loaded) pluralStringResource(R.plurals.export_matches, count, count) else stringResource(R.string.export_counting), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ChipRow(label: String, emptyText: String?, chips: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = p.muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        // The row is as high as one chip from the start, loaded or empty.
        Box(Modifier.heightIn(min = 36.dp)) {
            if (emptyText != null) Text(emptyText, Modifier.align(Alignment.CenterStart), color = p.muted)
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
        }
    }
}

@Composable
internal fun DateBox(date: LocalDate?, onClick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Row(
        modifier
            .clip(m.partShape)
            .border(BorderStroke(1.5.dp, p.border), m.partShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.export_pick_dates), onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Calendar, null, tint = p.muted, modifier = Modifier.size(18.dp))
        Text(filterDate(LocalContext.current, date), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = ellipsis)
    }
}
