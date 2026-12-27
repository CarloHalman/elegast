package nl.elegast.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.toggled
import nl.elegast.app.ui.TagChips
import nl.elegast.core.Elegast
import androidx.compose.ui.res.stringResource

/**
 * Adds tags to a note that is already saved, with the same words as the tag step: typed words and ticked tags. The core
 * keeps the tags the note has and makes a tag of a word that matches none. It sits inline under the tags of the note.
 */
@Composable
internal fun AddTags(elegast: Elegast, noteId: String, onDone: () -> Unit) {
    val m = LocalMetrics.current
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle(emptyList())
    var typed by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = m.d(16)).padding(bottom = m.d(10)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(typed, { typed = it }, Modifier.fillMaxWidth(), placeholder = stringResource(R.string.note_type_tags))
        TagChips(tags, picked) { picked = picked.toggled(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ElegastButton(
                stringResource(R.string.action_add),
                {
                    elegast.finishTagging(noteId, typed, picked)
                    onDone()
                },
                enabled = typed.isNotBlank() || picked.isNotEmpty(),
            )
            ElegastButton(stringResource(R.string.action_cancel), onDone, ghost = true)
        }
    }
}
