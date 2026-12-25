package nl.voicenotes.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.voicenotes.core.Tag
import nl.voicenotes.core.TagResult
import nl.voicenotes.core.VoiceNotes

@Composable
fun TagListScreen(voiceNotes: VoiceNotes, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val tags by remember { voiceNotes.tags() }.collectAsStateWithLifecycle(emptyList())
    TextButton(onClick = onBack) { Text("Back") }
    Text("Tags", style = MaterialTheme.typography.titleLarge)
    if (tags.isEmpty()) Text("No tags yet. Tags are made when you tag a note.", Modifier.padding(top = 8.dp))
    LazyColumn {
        items(tags, key = { it.id }) { tag ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(tag.id) }.padding(vertical = 8.dp)) {
                Text(tag.label)
                Text("${tag.noteCount} notes" + if (tag.about.isNotEmpty()) "  ${tag.about}" else "", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun TagEditScreen(voiceNotes: VoiceNotes, id: String, onBack: () -> Unit) {
    val tags by remember { voiceNotes.tags() }.collectAsStateWithLifecycle(emptyList())
    val tag: Tag? = tags.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var mergeWith by remember { mutableStateOf<String?>(null) }
    var newAlias by remember { mutableStateOf("") }
    var label by remember(tag?.label) { mutableStateOf(tag?.label.orEmpty()) }
    var about by remember(tag?.about) { mutableStateOf(tag?.about.orEmpty()) }

    LaunchedEffect(tags, tag) { if (tags.isNotEmpty() && tag == null) onBack() }
    TextButton(onClick = onBack) { Text("Back") }
    val current = tag ?: return

    fun perform(action: suspend () -> TagResult) {
        scope.launch { message = (action() as? TagResult.Refused)?.message }
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), label = { Text("Label") }, singleLine = true)
        Button(onClick = { perform { voiceNotes.renameTag(id, label) } }, enabled = label.trim() != current.label) { Text("Rename") }
        OutlinedTextField(about, { about = it }, Modifier.fillMaxWidth(), label = { Text("About") })
        Button(onClick = { scope.launch { voiceNotes.setTagAbout(id, about) } }, enabled = about.trim() != current.about) { Text("Save about") }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Text("Aliases", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        current.aliases.forEach { alias ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(alias, Modifier.padding(top = 12.dp))
                TextButton(onClick = { perform { voiceNotes.removeTagAlias(id, alias) } }) { Text("Remove") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(newAlias, { newAlias = it }, Modifier.weight(1f), label = { Text("New alias") }, singleLine = true)
            Button(onClick = {
                perform { voiceNotes.addTagAlias(id, newAlias).also { if (it == TagResult.Ok) newAlias = "" } }
            }, enabled = newAlias.isNotBlank()) { Text("Add") }
        }

        Text("Related tags", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        val others = tags.filter { it.id != id }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(others, key = { it.id }) { other ->
                val linked = current.related.any { it.id == other.id }
                FilterChip(
                    selected = linked,
                    onClick = { scope.launch { if (linked) voiceNotes.unlinkTags(id, other.id) else voiceNotes.linkTags(id, other.id) } },
                    label = { Text(other.label) },
                )
            }
        }

        Text("Merge another tag into this one", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(others, key = { it.id }) { other ->
                FilterChip(selected = mergeWith == other.id, onClick = { mergeWith = other.id }, label = { Text(other.label) })
            }
        }
        Button(onClick = {
            val merged = mergeWith ?: return@Button
            mergeWith = null
            perform { voiceNotes.mergeTags(id, merged) }
        }, enabled = mergeWith != null) { Text("Merge") }
    }
}
