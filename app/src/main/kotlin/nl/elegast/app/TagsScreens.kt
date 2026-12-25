package nl.elegast.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.elegast.app.ui.ConfirmDialog
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.SectionLabel
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.ellipsis
import nl.elegast.core.Elegast
import nl.elegast.core.Tag
import nl.elegast.core.TagResult

/** Every tag, sorted by label, and a button that makes a new one. */
@Composable
fun TagsScreen(elegast: Elegast, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var newLabel by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(adding) { if (adding) focus.requestFocus() }

    fun add() {
        if (newLabel.isBlank()) return
        scope.launch {
            when (val result = elegast.createTag(newLabel)) {
                TagResult.Ok -> {
                    newLabel = ""
                    adding = false
                }
                is TagResult.Refused -> message = result.message
            }
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar("Tags", onBack)
        if (tags.isEmpty()) Text("No tags yet. A word you type in the tag step becomes a tag.", Modifier.padding(m.d(16)), color = p.muted)
        LazyColumn(Modifier.weight(1f).padding(horizontal = m.d(16))) {
            items(tags, key = { it.id }) { tag ->
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(tag.id) }.padding(vertical = m.d(12)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tag.label, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf(tag.about.takeIf { it.isNotBlank() }, noteCount(tag.noteCount)).filterNotNull().joinToString(", "),
                                color = p.muted,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = ellipsis,
                            )
                        }
                        Icon(Icons.ChevronRight, null, tint = p.muted, modifier = Modifier.size(20.dp))
                    }
                    Divider()
                }
            }
            item {
                Column(Modifier.padding(vertical = m.d(16)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (adding) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Field(
                                newLabel,
                                {
                                    newLabel = it
                                    message = null
                                },
                                Modifier.weight(1f).focusRequester(focus),
                                placeholder = "Label of the new tag",
                                onDone = ::add,
                            )
                            ElegastButton("Add", ::add, enabled = newLabel.isNotBlank())
                        }
                        message?.let { Text(it, color = p.mark2) }
                    } else {
                        ElegastButton("New tag", { adding = true }, Modifier.fillMaxWidth(), ghost = true, icon = Icons.Plus)
                    }
                }
            }
        }
    }
}

/**
 * One tag: its main label, an about text and the aliases. Words like the aliases are turned into the main label. What is
 * typed in the label or the about field is saved when the page is left.
 */
@Composable
fun TagPage(elegast: Elegast, id: String, onBack: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    val tag: Tag? = tags.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var mergeWithId by rememberSaveable { mutableStateOf<String?>(null) }
    var newAlias by rememberSaveable { mutableStateOf("") }
    var labelDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var aboutDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val label = labelDraft ?: tag?.label.orEmpty()
    val about = aboutDraft ?: tag?.about.orEmpty()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }

    /** Leaves the page once, also when the tag list and the delete both ask for it. */
    fun close() {
        if (closed) return
        closed = true
        onBack()
    }

    // The tag is gone, for example after a merge.
    LaunchedEffect(tags, tag) { if (tags.isNotEmpty() && tag == null) close() }

    /** Saves the two text fields, then leaves. A refused label keeps the page open with the reason. */
    fun leave() {
        val current = tag
        if (current == null) {
            close()
            return
        }
        scope.launch {
            if (about.trim() != current.about) {
                val result = elegast.setTagAbout(id, about)
                if (result is TagResult.Refused) {
                    message = result.message
                    return@launch
                }
            }
            if (label.trim() != current.label && label.isNotBlank()) {
                val result = elegast.renameTag(id, label)
                if (result is TagResult.Refused) {
                    message = result.message
                    return@launch
                }
            }
            close()
        }
    }
    BackHandler { leave() }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(tag?.label ?: "Tag", ::leave)
        val current = tag ?: return@Column
        fun perform(action: suspend () -> TagResult) {
            scope.launch { message = (action() as? TagResult.Refused)?.message }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(m.d(16))) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Main label")
                Field(label, { labelDraft = it }, Modifier.fillMaxWidth())
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("About")
                Field(about, { aboutDraft = it }, Modifier.fillMaxWidth(), singleLine = false, minLines = 3)
            }
            message?.let { Text(it, color = p.mark2) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Aliases", Modifier.padding(bottom = 0.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    current.aliases.filter { !it.equals(current.label, ignoreCase = true) }.forEach { alias ->
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(p.surface)
                                .clickable(role = Role.Button, onClickLabel = "Remove alias $alias") { perform { elegast.removeTagAlias(id, alias) } }
                                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(alias, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Close, "Remove alias $alias", tint = p.muted, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(newAlias, { newAlias = it }, Modifier.weight(1f), placeholder = "New alias")
                    ElegastButton("Add", {
                        perform { elegast.addTagAlias(id, newAlias).also { if (it == TagResult.Ok) newAlias = "" } }
                    }, enabled = newAlias.isNotBlank())
                }
                Text("Words like these are turned into the main label.", color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
            val others = tags.filter { it.id != id }
            if (others.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Merge another tag into this one", Modifier.padding(bottom = 0.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        others.forEach { other -> ElegastChip(other.label, selected = false, onClick = { mergeWithId = other.id }) }
                    }
                }
            }
            ElegastButton("Delete tag", { confirmDelete = true }, Modifier.fillMaxWidth(), ghost = true, icon = Icons.Trash)
        }
    }
    tags.firstOrNull { it.id == mergeWithId }?.let { other ->
        ConfirmDialog(
            title = "Merge ${other.label} into ${tag?.label.orEmpty()}?",
            text = "The notes and the aliases of ${other.label} move to ${tag?.label.orEmpty()}, and ${other.label} is removed. This cannot be undone.",
            confirm = "Merge",
            onConfirm = {
                mergeWithId = null
                scope.launch { message = (elegast.mergeTags(id, other.id) as? TagResult.Refused)?.message }
            },
            onDismiss = { mergeWithId = null },
        )
    }
    if (confirmDelete) {
        val name = tag?.label.orEmpty()
        val count = tag?.noteCount ?: 0
        val notes = when (count) {
            0 -> "No note has it."
            1 -> "It is taken off 1 note. The note and its text stay."
            else -> "It is taken off $count notes. The notes and their text stay."
        }
        ConfirmDialog(
            title = "Delete $name?",
            text = "The tag and its aliases are removed. $notes This cannot be undone.",
            confirm = "Delete",
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    when (val result = elegast.deleteTag(id)) {
                        TagResult.Ok -> close()
                        is TagResult.Refused -> message = result.message
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
