package nl.elegast.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.TOUCH_TARGET
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.ellipsis
import nl.elegast.core.Elegast
import nl.elegast.core.NoteStatus
import androidx.compose.ui.res.stringResource

/**
 * A link to the note made last or opened last, at the left of the top bar. It stays after the transcript has faded. Without a
 * note it is empty, and the bar keeps its height either way.
 */
@Composable
internal fun LastNoteLink(elegast: Elegast, onOpen: (String) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val context = LocalContext.current
    val opened = remember(context) { RecordPrefs(context) }
    val openedId = opened.openedId
    // Only the newest note and the one opened, not the whole list, so a change to any note costs little here.
    val notes by remember(elegast, openedId) { elegast.latestNotes(openedId) }.collectAsStateWithLifecycle(emptyList())
    val note = lastNote(notes, openedId, opened.openedAtMillis)
    Box(modifier.heightIn(min = TOUCH_TARGET), contentAlignment = Alignment.CenterStart) {
        if (note != null) {
            Row(
                Modifier
                    .heightIn(min = TOUCH_TARGET)
                    .clip(m.partShape)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.record_open_last)) { onOpen(note.id) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.record_last_note, note.title.ifBlank { stringResource(if (note.status == NoteStatus.DONE) R.string.title_no_speech else R.string.record_untitled) }), color = p.accentText, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.ChevronRight, null, tint = p.accentText, modifier = Modifier.size(18.dp))
            }
        }
    }
}
