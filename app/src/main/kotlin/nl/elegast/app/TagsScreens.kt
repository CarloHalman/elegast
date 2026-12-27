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
import nl.elegast.app.ui.touchTarget
import nl.elegast.app.ui.TopBar
import nl.elegast.app.ui.ellipsis
import nl.elegast.core.Elegast
import nl.elegast.core.Tag
import nl.elegast.core.TagResult
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalContext

/** Every tag, sorted by label, and a button that makes a new one. */
@Composable
fun TagsScreen(elegast: Elegast, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    // Null until the list is there, so "no tags yet" is never shown while it loads.
    val loaded by remember { elegast.tags() }.collectAsStateWithLifecycle<List<Tag>?>(null)
    val tags = loaded.orEmpty()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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
                is TagResult.Refused -> message = failureText(context, result.reason, result.args)
            }
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(stringResource(R.string.tags_title), onBack)
        if (loaded == null) Text(stringResource(R.string.common_loading), Modifier.padding(m.d(16)), color = p.muted)
        else if (tags.isEmpty()) Text(stringResource(R.string.tags_empty), Modifier.padding(m.d(16)), color = p.muted)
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
                                listOf(tag.about.takeIf { it.isNotBlank() }, noteCount(LocalContext.current, tag.noteCount)).filterNotNull().joinToString(", "),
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
                                placeholder = stringResource(R.string.tags_new_label),
                                onDone = ::add,
                            )
                            ElegastButton(stringResource(R.string.action_add), ::add, enabled = newLabel.isNotBlank())
                        }
                        message?.let { Text(it, color = p.mark2) }
                    } else {
                        ElegastButton(stringResource(R.string.tags_new), { adding = true }, Modifier.fillMaxWidth(), ghost = true, icon = Icons.Plus)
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
    val loaded by remember { elegast.tags() }.collectAsStateWithLifecycle<List<Tag>?>(null)
    val tags = loaded.orEmpty()
    val tag: Tag? = tags.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var newAlias by rememberSaveable { mutableStateOf("") }
    var labelDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var aboutDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val label = labelDraft ?: tag?.label.orEmpty()
    val about = aboutDraft ?: tag?.about.orEmpty()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // Taking off a name is asked first, so a tap that slips does not lose a name the notes were tagged with.
    var confirmAlias by rememberSaveable { mutableStateOf<String?>(null) }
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
                    message = failureText(context, result.reason, result.args)
                    return@launch
                }
            }
            if (label.trim() != current.label && label.isNotBlank()) {
                val result = elegast.renameTag(id, label)
                if (result is TagResult.Refused) {
                    message = failureText(context, result.reason, result.args)
                    return@launch
                }
            }
            close()
        }
    }
    BackHandler { leave() }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(tag?.label ?: stringResource(R.string.tag_default_title), ::leave)
        val current = tag ?: run {
            Text(stringResource(if (loaded == null) R.string.common_loading else R.string.tag_not_found), Modifier.padding(m.d(16)), color = p.muted)
            return@Column
        }
        fun perform(action: suspend () -> TagResult) {
            scope.launch { message = (action() as? TagResult.Refused)?.let { failureText(context, it.reason, it.args) } }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = m.d(16)).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(m.d(16))) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel(stringResource(R.string.tag_main_label))
                Field(label, { labelDraft = it }, Modifier.fillMaxWidth())
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel(stringResource(R.string.tag_about))
                Field(about, { aboutDraft = it }, Modifier.fillMaxWidth(), singleLine = false, minLines = 3)
            }
            message?.let { Text(it, color = p.mark2) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.tag_aliases), Modifier.padding(bottom = 0.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    current.aliases.filter { !it.equals(current.label, ignoreCase = true) }.forEach { alias ->
                        Row(
                            Modifier
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.tag_remove_alias, alias)) { confirmAlias = alias }
                                .touchTarget()
                                .clip(CircleShape)
                                .background(p.surface)
                                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(alias, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Close, stringResource(R.string.tag_remove_alias, alias), tint = p.muted, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(newAlias, { newAlias = it }, Modifier.weight(1f), placeholder = stringResource(R.string.tag_new_alias))
                    ElegastButton(stringResource(R.string.action_add), {
                        perform { elegast.addTagAlias(id, newAlias).also { if (it == TagResult.Ok) newAlias = "" } }
                    }, enabled = newAlias.isNotBlank())
                }
                Text(stringResource(R.string.tag_aliases_hint), color = p.muted, style = MaterialTheme.typography.bodySmall)
            }
            ElegastButton(stringResource(R.string.tag_delete), { confirmDelete = true }, Modifier.fillMaxWidth(), ghost = true, icon = Icons.Trash)
        }
    }
    confirmAlias?.let { alias ->
        ConfirmDialog(
            title = stringResource(R.string.tag_alias_remove_title, alias),
            text = stringResource(R.string.tag_alias_remove_text),
            confirm = stringResource(R.string.tag_alias_remove),
            onConfirm = {
                confirmAlias = null
                scope.launch { message = (elegast.removeTagAlias(id, alias) as? TagResult.Refused)?.let { failureText(context, it.reason, it.args) } }
            },
            onDismiss = { confirmAlias = null },
        )
    }
    if (confirmDelete) {
        val name = tag?.label.orEmpty()
        val count = tag?.noteCount ?: 0
        val notes = when (count) {
            0 -> stringResource(R.string.tag_delete_no_note)
            else -> pluralStringResource(R.plurals.tag_delete_taken_off, count, count)
        }
        ConfirmDialog(
            title = stringResource(R.string.models_delete_title, name),
            text = stringResource(R.string.tag_delete_text, notes),
            confirm = stringResource(R.string.action_delete),
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    when (val result = elegast.deleteTag(id)) {
                        TagResult.Ok -> close()
                        is TagResult.Refused -> message = failureText(context, result.reason, result.args)
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
