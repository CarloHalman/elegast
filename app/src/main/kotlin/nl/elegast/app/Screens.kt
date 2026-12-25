package nl.elegast.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import nl.elegast.core.ModelState
import nl.elegast.core.Note
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary
import nl.elegast.core.RecordingState
import nl.elegast.core.Settings
import nl.elegast.core.Elegast

private val listDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun clock(ms: Long): String {
    val total = ms / 1000
    return if (total >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
    }
}

private fun formatBytes(bytes: Long): String = String.format(Locale.ROOT, "%.0f MB", bytes / 1_048_576.0)

private fun parseDay(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

@Composable
fun ColumnScope.LibraryScreen(
    elegast: Elegast,
    onToggleRecording: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    onExport: (List<String>?) -> Unit,
) {
    val recording by elegast.recordingState.collectAsStateWithLifecycle()
    val model by elegast.modelState.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf<NoteMode?>(null) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val chosenTags = remember { mutableStateListOf<String>() }
    val allTags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val zone = ZoneId.systemDefault()
    val filter = NoteFilter(
        fromMillis = parseDay(from)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli(),
        toMillis = parseDay(to)?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1),
        mode = mode,
        tagIds = chosenTags.toSet(),
    )
    val notes by remember(query, filter) { elegast.notes(query, filter) }.collectAsStateWithLifecycle(emptyList())
    val selected: SnapshotStateList<String> = remember { mutableStateListOf() }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Elegast", style = MaterialTheme.typography.headlineSmall)
        TextButton(onClick = onSettings) { Text("Settings") }
    }
    RecordButton(recording, onToggleRecording)
    if (model !is ModelState.Ready) {
        Text("The transcription model is not on this phone yet. Notes are recorded and wait. Open Settings to download it.", Modifier.padding(vertical = 4.dp))
    }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search in notes") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = mode == null, onClick = { mode = null }, label = { Text("All") })
        FilterChip(selected = mode == NoteMode.QUICK, onClick = { mode = NoteMode.QUICK }, label = { Text("Quick") })
        FilterChip(selected = mode == NoteMode.MEETING, onClick = { mode = NoteMode.MEETING }, label = { Text("Meeting") })
    }
    if (allTags.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(allTags, key = { it.id }) { tag ->
                FilterChip(
                    selected = tag.id in chosenTags,
                    onClick = { if (tag.id in chosenTags) chosenTags.remove(tag.id) else chosenTags.add(tag.id) },
                    label = { Text(tag.label) },
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(from, { from = it }, Modifier.weight(1f), label = { Text("From yyyy-mm-dd") }, singleLine = true)
        OutlinedTextField(to, { to = it }, Modifier.weight(1f), label = { Text("To yyyy-mm-dd") }, singleLine = true)
    }
    LazyColumn(Modifier.weight(1f)) {
        items(notes, key = { it.id }) { note ->
            NoteRow(
                note = note,
                checked = note.id in selected,
                onChecked = { if (it) selected.add(note.id) else selected.remove(note.id) },
                onOpen = { onOpen(note.id) },
                onRetry = { elegast.retry(note.id) },
            )
            HorizontalDivider()
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onExport(selected.toList()) }, enabled = selected.isNotEmpty()) { Text("Export selected (${selected.size})") }
        Button(onClick = { onExport(null) }) { Text("Export all") }
    }
}

@Composable
private fun RecordButton(state: RecordingState, onToggle: (Boolean) -> Unit) {
    val recording = state != RecordingState.Idle
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        while (state is RecordingState.Recording) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val label = when (state) {
        RecordingState.Idle -> "Tap to record"
        RecordingState.Starting -> "Starting"
        is RecordingState.Recording -> "Recording ${clock(now - state.startedAtMillis)}, tap to stop"
    }
    Button(onClick = { onToggle(recording) }, Modifier.fillMaxWidth().height(96.dp).padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun NoteRow(note: NoteSummary, checked: Boolean, onChecked: (Boolean) -> Unit, onOpen: () -> Unit, onRetry: () -> Unit) {
    val created = Instant.ofEpochMilli(note.createdAtMillis).atOffset(ZoneOffset.ofTotalSeconds(note.utcOffsetSeconds))
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 6.dp)) {
        Checkbox(checked, onChecked)
        Column(Modifier.weight(1f)) {
            Text(note.title.ifEmpty { "(recording)" }, maxLines = 1)
            val parts = listOfNotNull(
                created.format(listDate),
                clock(note.durationMs),
                note.mode.id,
                note.language,
                note.status.name.lowercase().takeIf { note.status != NoteStatus.DONE },
                "audio removed".takeIf { note.audioRemoved },
                note.tags.joinToString(" ") { "#$it" }.takeIf { note.tags.isNotEmpty() },
            )
            Text(parts.joinToString("  "), style = MaterialTheme.typography.bodySmall)
            note.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        if (note.status == NoteStatus.FAILED) TextButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
fun DetailScreen(elegast: Elegast, id: String, onBack: () -> Unit, onExport: () -> Unit) {
    val note: Note? by remember(id) { elegast.note(id) }.collectAsStateWithLifecycle(null)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        TextButton(onClick = onExport) { Text("Export") }
        if (note?.summary?.status == NoteStatus.FAILED) TextButton(onClick = { elegast.retry(id) }) { Text("Retry") }
        TextButton(onClick = {
            elegast.delete(listOf(id))
            onBack()
        }) { Text("Delete") }
    }
    val current = note ?: return
    Text(current.summary.title.ifEmpty { "(recording)" }, style = MaterialTheme.typography.titleLarge)
    Text(
        listOfNotNull(
            Instant.ofEpochMilli(current.summary.createdAtMillis).atOffset(ZoneOffset.ofTotalSeconds(current.summary.utcOffsetSeconds)).format(listDate),
            clock(current.summary.durationMs),
            current.summary.mode.id,
            current.summary.language,
            current.summary.status.name.lowercase(),
            "audio removed".takeIf { current.summary.audioRemoved },
        ).joinToString("  "),
        style = MaterialTheme.typography.bodySmall,
    )
    if (current.summary.tags.isNotEmpty()) Text(current.summary.tags.joinToString(" ") { "#$it" }, style = MaterialTheme.typography.bodySmall)
    current.summary.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        current.segments.forEach { segment ->
            val speaker = segment.speaker?.let { " \u00b7 $it" }.orEmpty()
            Text(clock(segment.startMs) + speaker, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 10.dp))
            Text(segment.text)
        }
    }
}

@Composable
fun SettingsScreen(elegast: Elegast, onBack: () -> Unit, onPickExportFolder: () -> Unit, onTags: () -> Unit) {
    val model by elegast.modelState.collectAsStateWithLifecycle()
    val settings by elegast.settings.collectAsStateWithLifecycle()
    var url by remember(settings.modelUrl) { mutableStateOf(settings.modelUrl) }
    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) elegast.importModel(uri.toString())
    }
    TextButton(onClick = onBack) { Text("Back") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Transcription model", style = MaterialTheme.typography.titleMedium)
        Text(
            when (val state = model) {
                ModelState.Missing -> "Not on this phone. Download is about 466 MB and needs about 640 MB when unpacked."
                is ModelState.Downloading -> "Downloading ${formatBytes(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${formatBytes(state.bytesTotal)}" else ""
                is ModelState.Unpacking -> "Unpacking ${formatBytes(state.bytesDone)}" + if (state.bytesTotal > 0) " of ${formatBytes(state.bytesTotal)}" else ""
                is ModelState.Ready -> "Ready, ${formatBytes(state.sizeBytes)} on this phone"
                is ModelState.Failed -> "Failed: ${state.message}"
            },
        )
        OutlinedTextField(url, { url = it; elegast.setModelUrl(it) }, Modifier.fillMaxWidth(), label = { Text("Download address") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val busy = model is ModelState.Downloading || model is ModelState.Unpacking
            Button(onClick = { elegast.downloadModel() }, enabled = !busy && model !is ModelState.Ready) { Text("Download") }
            Button(onClick = { elegast.cancelModelDownload() }, enabled = busy) { Text("Cancel") }
            Button(onClick = { elegast.deleteModel() }, enabled = !busy && model is ModelState.Ready) { Text("Delete") }
        }
        Button(onClick = { importArchive.launch(arrayOf("*/*")) }, enabled = model !is ModelState.Ready) { Text("Import archive from a file") }
        Text("Export folder", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text(settings.exportFolderUri ?: "Not chosen yet")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPickExportFolder) { Text("Choose folder") }
            Button(onClick = { elegast.setExportFolder(null) }, enabled = settings.exportFolderUri != null) { Text("Clear") }
        }
        AudioLimits(elegast, settings)
        Text("Tags", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Button(onClick = onTags) { Text("Open the tag list") }
    }
}

@Composable
private fun AudioLimits(elegast: Elegast, settings: Settings) {
    val gib = 1024.0 * 1024 * 1024
    var noSizeLimit by remember(settings.maxAudioBytes) { mutableStateOf(settings.maxAudioBytes == null) }
    var sizeText by remember(settings.maxAudioBytes) { mutableStateOf(settings.maxAudioBytes?.let { String.format(Locale.ROOT, "%.1f", it / gib).removeSuffix(".0") }.orEmpty()) }
    var noAgeLimit by remember(settings.maxAudioAgeMonths) { mutableStateOf(settings.maxAudioAgeMonths == null) }
    var ageText by remember(settings.maxAudioAgeMonths) { mutableStateOf(settings.maxAudioAgeMonths?.toString().orEmpty()) }
    val bytes = if (noSizeLimit) null else sizeText.toDoubleOrNull()?.takeIf { it >= 0 }?.let { (it * gib).toLong() }
    val months = if (noAgeLimit) null else ageText.toIntOrNull()?.takeIf { it >= 1 }
    val valid = (noSizeLimit || bytes != null) && (noAgeLimit || months != null)

    Text("Audio storage", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
    Text("When a limit is passed, the oldest audio files are deleted. Notes, text and tags stay.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(settings.keepNoAudio, { elegast.setKeepNoAudio(it) })
        Text("Keep no audio: delete it once the note is transcribed")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(sizeText, { sizeText = it }, Modifier.weight(1f), label = { Text("Largest total size, GB") }, singleLine = true, enabled = !noSizeLimit)
        Checkbox(noSizeLimit, { noSizeLimit = it })
        Text("No limit")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(ageText, { ageText = it }, Modifier.weight(1f), label = { Text("Longest age, months") }, singleLine = true, enabled = !noAgeLimit)
        Checkbox(noAgeLimit, { noAgeLimit = it })
        Text("No limit")
    }
    Button(onClick = { elegast.setAudioLimits(bytes, months) }, enabled = valid) { Text("Save limits") }
}
