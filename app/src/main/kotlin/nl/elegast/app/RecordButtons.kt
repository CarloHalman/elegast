package nl.elegast.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.ellipsis
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/**
 * The two start buttons above the library shelf, together 396 by 77 dp with 24 dp at the sides, as wide as the screen
 * allows. Meeting is on the left and Note on the right, where the thumb is, with the same 24 dp between them. While a
 * note records, one Stop button takes the place of both, at the same height and over the same width.
 */
@Composable
fun RecordButtons(state: RecordingState, onStart: (NoteMode) -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.fillMaxWidth().padding(top = 12.dp, bottom = RECORD_BOTTOM_MARGIN)) {
        Row(Modifier.recordWidth().height(77.dp), horizontalArrangement = Arrangement.spacedBy(RECORD_SIDE_MARGIN)) {
            if (state != RecordingState.Idle) {
                RecordButton(
                    Icons.Stop, stringResource(R.string.action_stop), p.rec, p.onRec,
                    Modifier.weight(1f).testTag("record stop"), stringResource(R.string.record_stop_recording), onStop,
                )
            } else {
                RecordButton(
                    Icons.Users, stringResource(NoteMode.MEETING.buttonLabel()), p.accent, p.onAccent,
                    Modifier.weight(1f).testTag("record meeting"), null,
                ) { onStart(NoteMode.MEETING) }
                RecordButton(
                    Icons.Mic, stringResource(NoteMode.NOTE.buttonLabel()), p.accent, p.onAccent,
                    Modifier.weight(1f).testTag("record note"), null,
                ) { onStart(NoteMode.NOTE) }
            }
        }
    }
}

@Composable
private fun RecordButton(icon: ImageVector, label: String, fill: Color, on: Color, modifier: Modifier, clickLabel: String?, onClick: () -> Unit) {
    val soft = min(LocalMetrics.current.button, 20.dp)
    Row(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(soft))
            .background(fill)
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = on, modifier = Modifier.size(26.dp))
        Text(label, color = on, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = ellipsis)
    }
}
