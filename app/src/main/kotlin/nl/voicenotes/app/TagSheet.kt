package nl.voicenotes.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.voicenotes.core.StartResult
import nl.voicenotes.core.VoiceNotes

private const val AUTO_CLOSE_MS = 5000L

/** Shows the tag sheet while a stopped note waits for its tag step. */
@Composable
fun TagPromptHost(voiceNotes: VoiceNotes) {
    val prompt by voiceNotes.tagPrompt.collectAsStateWithLifecycle()
    prompt?.let { TagSheet(voiceNotes, it) }
}

private enum class Speaking { IDLE, RECORDING, READING }

/** Closes and saves without tags after 5 seconds, unless it is touched. Closing the sheet saves what was entered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagSheet(voiceNotes: VoiceNotes, noteId: String) {
    val scope = rememberCoroutineScope()
    val tags by remember { voiceNotes.tags() }.collectAsStateWithLifecycle(emptyList())
    var typed by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    var touched by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(Speaking.IDLE) }
    var message by remember { mutableStateOf<String?>(null) }

    fun save() {
        scope.launch { voiceNotes.finishTagging(noteId, typed, picked.toList()) }
    }

    LaunchedEffect(touched) {
        if (!touched) {
            delay(AUTO_CLOSE_MS)
            voiceNotes.finishTagging(noteId, "", emptyList())
        }
    }
    DisposableEffect(Unit) { onDispose { voiceNotes.cancelTagClip() } }

    fun toggleSpeaking() {
        when (speaking) {
            Speaking.IDLE -> when (voiceNotes.startTagClip()) {
                StartResult.STARTED -> speaking = Speaking.RECORDING
                StartResult.NEEDS_MICROPHONE_PERMISSION -> message = "The microphone permission is missing"
                else -> message = "The microphone could not start"
            }
            Speaking.RECORDING -> {
                speaking = Speaking.READING
                scope.launch {
                    val result = voiceNotes.finishTagClip()
                    typed = (typed.trimEnd() + " " + result.words.joinToString(" ")).trim()
                    message = result.error
                    speaking = Speaking.IDLE
                }
            }
            Speaking.READING -> Unit
        }
    }

    ModalBottomSheet(onDismissRequest = ::save, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            touched = true
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Tags", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Tags, separated by spaces") })
            if (tags.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tags, key = { it.id }) { tag ->
                        FilterChip(
                            selected = tag.id in picked,
                            onClick = { if (tag.id in picked) picked.remove(tag.id) else picked.add(tag.id) },
                            label = { Text(tag.label) },
                        )
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = ::toggleSpeaking, enabled = speaking != Speaking.READING) {
                    Text(
                        when (speaking) {
                            Speaking.IDLE -> "Speak"
                            Speaking.RECORDING -> "Stop"
                            Speaking.READING -> "Reading"
                        },
                    )
                }
                Button(onClick = ::save, enabled = speaking != Speaking.READING) { Text("OK") }
            }
        }
    }
}
