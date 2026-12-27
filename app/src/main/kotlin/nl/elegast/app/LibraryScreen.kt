package nl.elegast.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.Meta
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.clock
import nl.elegast.app.ui.ellipsis
import nl.elegast.app.ui.toggled
import nl.elegast.app.ui.touchTarget
import nl.elegast.core.Elegast
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalContext
import androidx.annotation.StringRes

private enum class FilterPage { MAIN, MODE, TAGS, LANGUAGE }

/** Search by content, a filter menu and the list of notes. Long press selects notes for export or delete. */
@Composable
fun LibraryScreen(elegast: Elegast, onBack: () -> Unit, onOpen: (String) -> Unit, onExport: (List<String>?) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(stateSaver = LibraryFilter.Saver) { mutableStateOf(LibraryFilter()) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(FilterPage.MAIN) }
    var dateDialog by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val selected = rememberSaveable(saver = listSaver<SnapshotStateList<String>, String>({ ArrayList(it) }, { it.toMutableStateList() })) { mutableStateListOf<String>() }
    val allTags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val coreFilter: NoteFilter = remember(filter) { filter.toCore() }
    val loadedNotes by remember(query, coreFilter) { elegast.notes(query, coreFilter) }.collectAsStateWithLifecycle<List<NoteSummary>?>(null)
    val notes = loadedNotes.orEmpty()
    val languages by remember { elegast.languages() }.collectAsStateWithLifecycle(emptyList())
    val selecting = selected.isNotEmpty()
    // A note that is deleted or filtered away can no longer be selected, so a selection never holds hidden notes.
    LaunchedEffect(loadedNotes) {
        val shown = loadedNotes?.map { it.id }?.toSet() ?: return@LaunchedEffect
        selected.removeAll { it !in shown }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        if (selecting) {
            TopBar(stringResource(R.string.library_selected, selected.size), onBack = { selected.clear() }) {
                val allSelected = notes.isNotEmpty() && notes.all { it.id in selected }
                // An icon with a description, like the other two, so the title keeps its room in every language.
                val toggleAll = stringResource(if (allSelected) R.string.library_select_none else R.string.library_select_all)
                IconBtn(if (allSelected) Icons.ListX else Icons.ListChecks, toggleAll, {
                    selected.clear()
                    if (!allSelected) selected.addAll(notes.map { it.id })
                })
                IconBtn(Icons.Share, stringResource(R.string.library_export_selected), { onExport(selected.toList()) })
                IconBtn(Icons.Trash, stringResource(R.string.library_delete_selected), { confirmDelete = true })
            }
        } else {
            TopBar(stringResource(R.string.library_title), onBack) {
                IconBtn(Icons.Share, stringResource(R.string.library_export_notes), { onExport(null) })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.d(16)).padding(bottom = m.d(10)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Field(query, { query = it }, Modifier.weight(1f), placeholder = stringResource(R.string.library_search), leading = Icons.Search)
            Box {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp).clip(m.partShape).background(p.surface).clickable(role = Role.Button, onClickLabel = stringResource(R.string.library_filter)) {
                    page = FilterPage.MAIN
                    menuOpen = true
                }) {
                    Icon(Icons.ListFilter, stringResource(R.string.library_filter), tint = p.text, modifier = Modifier.size(22.dp))
                }
                if (filter.activeCount > 0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).defaultMinSize(20.dp, 20.dp).clip(CircleShape).background(p.accent).padding(horizontal = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(filter.activeCount.toString(), color = p.onAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
                FilterMenu(
                    open = menuOpen,
                    page = page,
                    filter = filter,
                    tags = allTags,
                    languages = languages,
                    onPage = { page = it },
                    onChange = { filter = it },
                    onDate = {
                        menuOpen = false
                        dateDialog = true
                    },
                    onDismiss = { menuOpen = false },
                )
            }
        }
        // Nothing is said about an empty list before the list has loaded.
        if (loadedNotes != null && notes.isEmpty()) {
            Text(
                stringResource(if (query.isBlank() && filter.activeCount == 0) R.string.library_empty else R.string.library_no_match),
                Modifier.padding(m.d(16)),
                color = p.muted,
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            items(notes, key = { it.id }) { note ->
                NoteRow(
                    note = note,
                    selected = note.id in selected,
                    selecting = selecting,
                    onClick = { if (selecting) toggle(selected, note.id) else onOpen(note.id) },
                    onLongClick = { toggle(selected, note.id) },
                    onRetry = { elegast.retry(note.id) },
                )
            }
        }
    }

    if (dateDialog) {
        DateRangeDialog(
            from = filter.from,
            to = filter.to,
            onApply = { from, to ->
                val (start, end) = orderedRange(from, to)
                filter = filter.copy(from = start, to = end)
                dateDialog = false
            },
            onDismiss = { dateDialog = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = if (selected.size == 1) stringResource(R.string.library_delete_title_one) else pluralStringResource(R.plurals.library_delete_title, selected.size, selected.size),
            text = stringResource(if (selected.size == 1) R.string.library_delete_text_one else R.string.library_delete_text_many),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                elegast.delete(selected.toList())
                selected.clear()
                confirmDelete = false
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

private fun toggle(list: MutableList<String>, id: String) {
    if (!list.remove(id)) list.add(id)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NoteRow(note: NoteSummary, selected: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onRetry: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val now = remember { AppClock.now() }
    Column(Modifier.background(if (selected) p.surface else p.bg.copy(alpha = 0f))) {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
                // While notes are picked, each row says whether it is one of them.
                .semantics { if (selecting) this.selected = selected }
                .padding(horizontal = m.d(16), vertical = m.d(11)),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f).testTag("note text")) {
                Text(listTitle(LocalContext.current, note.title, note.status), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ModeMark(note.mode)
                    Meta(clock(note.durationMs))
                    Meta(dayTimeLabel(LocalContext.current, note.createdAtMillis, note.utcOffsetSeconds, now))
                    note.language?.let { LanguageChip(it) }
                    if (note.status != NoteStatus.DONE) Meta(statusLabel(note.status))
                    if (note.audioRemoved) Meta(stringResource(R.string.note_audio_deleted))
                }
                if (note.tags.isNotEmpty()) Meta(note.tags.joinToString("  "))
                if (note.error != null || note.errorReason != null) Text(failureText(LocalContext.current, note.errorReason, count = note.errorCount), color = p.mark2, style = MaterialTheme.typography.bodySmall)
            }
            if (note.status == NoteStatus.FAILED) {
                // A small square icon, 48 dp so it stays easy to hit; the first size in the chain wins over the button's own 44 dp.
                IconBtn(Icons.Retry, stringResource(R.string.note_retry), onRetry, Modifier.size(48.dp), tint = p.accentText)
            }
            // The slot is there in every state, so starting to select moves nothing: titles and meta lines keep their width.
            Box(Modifier.padding(top = 2.dp).size(22.dp)) {
                if (selecting) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(m.partShape)
                            .background(if (selected) p.accent else p.bg.copy(alpha = 0f))
                            .border(BorderStroke(2.dp, if (selected) p.accent else p.muted), m.partShape),
                        contentAlignment = Alignment.Center,
                    ) { if (selected) Icon(Icons.Check, stringResource(R.string.state_selected), tint = p.onAccent, modifier = Modifier.size(14.dp)) }
                }
            }
        }
        Divider()
    }
}

/** The language of a note as a small outlined chip, 16 dp tall like the other parts of the meta line, so every row is as high. */
@Composable
private fun LanguageChip(code: String) {
    val p = LocalPalette.current
    Box(
        Modifier.testTag("language chip").heightIn(min = 16.dp).border(BorderStroke(1.dp, p.border), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(code.uppercase(), color = p.muted, fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun statusLabel(status: NoteStatus): String = stringResource(
    when (status) {
        NoteStatus.RECORDING -> R.string.status_recording
        NoteStatus.PENDING -> R.string.status_pending
        NoteStatus.TRANSCRIBING -> R.string.status_transcribing
        NoteStatus.DONE -> R.string.status_done
        NoteStatus.FAILED -> R.string.status_failed
    },
)

/** The name of a note mode as the screens show it. */
@StringRes
fun NoteMode.label(): Int = when (this) {
    NoteMode.QUICK -> R.string.mode_short_quick
    NoteMode.NOTE -> R.string.mode_short_note
    NoteMode.MEETING -> R.string.mode_short_meeting
}

/** A round marker for a quick note, a rounded square for a note and a square one for a meeting, with its name. */
@Composable
fun ModeMark(mode: NoteMode) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        ModeDot(mode)
        Text(stringResource(mode.label()), color = p.muted, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
    }
}

/** The marker of a mode without its name. */
@Composable
fun ModeDot(mode: NoteMode, size: Dp = 8.dp) {
    val p = LocalPalette.current
    Box(Modifier.size(size).background(if (mode == NoteMode.MEETING) p.mark2 else p.mark1, if (mode == NoteMode.QUICK) CircleShape else RoundedCornerShape(2.dp)))
}

@Composable
private fun FilterMenu(
    open: Boolean,
    page: FilterPage,
    filter: LibraryFilter,
    tags: List<nl.elegast.core.Tag>,
    languages: List<String>,
    onPage: (FilterPage) -> Unit,
    onChange: (LibraryFilter) -> Unit,
    onDate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalPalette.current
    // One size for every page of the menu, so it does not jump when a page opens.
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, modifier = Modifier.width(280.dp).heightIn(min = 280.dp)) {
        when (page) {
            FilterPage.MAIN -> {
                FilterItem(stringResource(R.string.filter_date), dateSummary(filter), onDate)
                FilterItem(stringResource(R.string.filter_mode), stringResource(filter.modes.singleOrNull()?.label() ?: R.string.filter_any), { onPage(FilterPage.MODE) })
                FilterItem(stringResource(R.string.filter_tags), when (filter.tagIds.size) { 0 -> stringResource(R.string.filter_any); 1 -> tags.firstOrNull { it.id in filter.tagIds }?.label ?: pluralStringResource(R.plurals.tag_count, 1, 1); else -> pluralStringResource(R.plurals.tag_count, filter.tagIds.size, filter.tagIds.size) }, { onPage(FilterPage.TAGS) })
                FilterItem(stringResource(R.string.filter_language), filter.languages.singleOrNull()?.let { languageName(LocalContext.current, it) } ?: stringResource(R.string.filter_any), { onPage(FilterPage.LANGUAGE) })
                Divider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.filter_clear), fontWeight = FontWeight.SemiBold) },
                    enabled = filter.activeCount > 0,
                    onClick = {
                        onChange(LibraryFilter())
                        onDismiss()
                    },
                )
            }
            FilterPage.MODE -> {
                BackItem(onPage)
                CheckItem(stringResource(R.string.filter_any), filter.modes.isEmpty()) { onChange(filter.copy(modes = emptySet())); onPage(FilterPage.MAIN) }
                NoteMode.entries.forEach { mode ->
                    CheckItem(stringResource(mode.label()), filter.modes == setOf(mode)) { onChange(filter.copy(modes = setOf(mode))); onPage(FilterPage.MAIN) }
                }
            }
            FilterPage.TAGS -> {
                BackItem(onPage)
                if (tags.isEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.filter_no_tags), color = p.muted) }, enabled = false, onClick = { })
                tags.forEach { tag ->
                    CheckItem(tag.label, tag.id in filter.tagIds) {
                        onChange(filter.copy(tagIds = filter.tagIds.toggled(tag.id)))
                    }
                }
            }
            FilterPage.LANGUAGE -> {
                BackItem(onPage)
                CheckItem(stringResource(R.string.filter_any), filter.languages.isEmpty()) { onChange(filter.copy(languages = emptySet())); onPage(FilterPage.MAIN) }
                languages.forEach { code ->
                    CheckItem(languageName(LocalContext.current, code), filter.languages == setOf(code)) { onChange(filter.copy(languages = setOf(code))); onPage(FilterPage.MAIN) }
                }
            }
        }
    }
}

@Composable
private fun dateSummary(filter: LibraryFilter): String {
    val context = LocalContext.current
    return when {
        filter.from == null && filter.to == null -> stringResource(R.string.filter_any)
        filter.from != null && filter.to != null && filter.from == filter.to -> filterDate(context, filter.from)
        else -> filterDate(context, filter.from).takeIf { filter.from != null }.orEmpty() + stringResource(R.string.filter_to) + filterDate(context, filter.to).takeIf { filter.to != null }.orEmpty()
    }.trim()
}

@Composable
private fun FilterItem(name: String, value: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    DropdownMenuItem(
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(value, Modifier.padding(start = 16.dp), color = p.muted, maxLines = 1, overflow = ellipsis)
                    Icon(Icons.ChevronRight, null, tint = p.muted, modifier = Modifier.size(18.dp))
                }
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun BackItem(onPage: (FilterPage) -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.filter_title), fontWeight = FontWeight.Bold) },
        leadingIcon = { Icon(Icons.ArrowLeft, stringResource(R.string.action_back), Modifier.size(18.dp)) },
        onClick = { onPage(FilterPage.MAIN) },
    )
}

@Composable
private fun CheckItem(label: String, checked: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    DropdownMenuItem(
        text = { Text(label, fontWeight = FontWeight.SemiBold) },
        trailingIcon = { if (checked) Icon(Icons.Check, stringResource(R.string.state_selected), tint = p.accentText, modifier = Modifier.size(18.dp)) },
        onClick = onClick,
    )
}

/** Two date fields, a start and an end. Each opens a calendar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRangeDialog(from: LocalDate?, to: LocalDate?, onApply: (LocalDate?, LocalDate?) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    // Kept across a turn of the phone, as epoch days, which a bundle can hold.
    var startDay by rememberSaveable { mutableStateOf(from?.toEpochDay()) }
    var endDay by rememberSaveable { mutableStateOf(to?.toEpochDay()) }
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val start = startDay?.let(LocalDate::ofEpochDay)
    val end = endDay?.let(LocalDate::ofEpochDay)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.filter_date_range)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DateField(stringResource(R.string.filter_start), start) { picking = true }
                DateField(stringResource(R.string.filter_end), end) { picking = false }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(start, end) }) { Text(stringResource(R.string.filter_apply), color = p.accentText, fontWeight = FontWeight.Bold) } },
        dismissButton = {
            Row {
                TextButton(onClick = { startDay = null; endDay = null }) { Text(stringResource(R.string.filter_clear_dates), color = p.text) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel), color = p.text) }
            }
        },
    )
    picking?.let { isStart ->
        val initial = (if (isStart) start else end) ?: (if (isStart) end else start) ?: Instant.ofEpochMilli(AppClock.now()).atZone(ZoneId.systemDefault()).toLocalDate()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis -> if (isStart) startDay = pickerMillisToDate(millis).toEpochDay() else endDay = pickerMillisToDate(millis).toEpochDay() }
                    picking = null
                }) { Text(stringResource(R.string.action_ok), color = p.accentText, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.action_cancel), color = p.text) } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun DateField(label: String, date: LocalDate?, onClick: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .touchTarget()
            .clip(m.partShape)
            .border(BorderStroke(1.5.dp, p.border), m.partShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(label, color = p.muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(filterDate(LocalContext.current, date), fontWeight = FontWeight.SemiBold)
        }
        Icon(Icons.Calendar, null, tint = p.muted, modifier = Modifier.size(18.dp))
    }
}
