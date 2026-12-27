package nl.elegast.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import androidx.compose.ui.res.stringResource

/**
 * The record button, 396 by 77 dp with 24 dp at the sides, as wide as the screen allows. With [lifted] it is as high above the
 * bottom edge as on the record screen, where the library shelf is below it. The big part starts a note of [mode], the default
 * action of the settings, and stops it again. The arrow part opens a menu with the other modes: a mode chosen there is passed
 * to [onPick], which starts it. While a note records the arrow and the menu are gone and Stop sits in the middle, so the
 * button keeps its height and its place. A mode that is not built yet is listed but cannot be chosen.
 */
@Composable
fun RecordSplitButton(state: RecordingState, mode: NoteMode, onToggle: (Boolean) -> Unit, onPick: (NoteMode) -> Unit, modifier: Modifier = Modifier, lifted: Boolean = true) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val recording = state != RecordingState.Idle
    val fill = if (recording) p.rec else p.accent
    val on = if (recording) p.onRec else p.onAccent
    val soft = min(m.button, 20.dp)
    var menu by remember { mutableStateOf(false) }
    // A menu left open when a note starts from elsewhere must not come back when it stops.
    LaunchedEffect(recording) { if (recording) menu = false }
    Box(modifier.fillMaxWidth().padding(top = 12.dp, bottom = if (lifted) RECORD_BOTTOM_MARGIN + SHELF_HEIGHT else RECORD_BOTTOM_MARGIN)) {
        Row(Modifier.recordWidth().height(77.dp)) {
            // While recording the arrow is gone and Stop sits in the middle, with the room of the arrow on both sides.
            // So a tap where the arrow was hits nothing, and the label has not moved.
            if (recording) Spacer(Modifier.width(ARROW_WIDTH))
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag("record button")
                    .clip(if (recording) RoundedCornerShape(soft) else RoundedCornerShape(topStart = soft, bottomStart = soft))
                    .background(fill)
                    .clickable(role = Role.Button, onClickLabel = stringResource(if (recording) R.string.record_stop_recording else R.string.record_a_note)) { onToggle(recording) }
                    // The label is in the middle of the whole button, arrow included. While idle the big part reaches under the
                    // arrow's room on the left, so the label has the same place in both states.
                    .padding(start = if (recording) 0.dp else ARROW_WIDTH),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (recording) Icons.Stop else Icons.Mic, null, tint = on, modifier = Modifier.size(26.dp).testTag("record button icon"))
                // Both labels are laid out and the other one is hidden, so the icon stays where it is when the label changes.
                Box {
                    val labels = listOf(stringResource(mode.buttonLabel()), stringResource(R.string.action_stop))
                    val shown = if (recording) labels[1] else labels[0]
                    labels.forEach { label ->
                        Text(
                            label,
                            if (label == shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics { },
                            color = on,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = ellipsis,
                        )
                    }
                }
            }
            if (recording) Spacer(Modifier.width(ARROW_WIDTH)) else Box(
                Modifier
                    .width(ARROW_WIDTH)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topEnd = soft, bottomEnd = soft))
                    .background(fill)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.record_more_types)) { menu = true },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.align(Alignment.CenterStart).padding(vertical = 16.dp).fillMaxHeight().width(1.5.dp).background(on.copy(alpha = 0.5f)))
                Icon(Icons.ChevronUp, stringResource(R.string.record_more_types), tint = on, modifier = Modifier.size(22.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.width(260.dp)) {
                    NoteMode.entries.filter { it != mode }.forEach { entry ->
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(entry.buttonLabel()), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            },
                            modifier = Modifier.heightIn(min = 56.dp),
                            leadingIcon = { ModeDot(entry, 12.dp) },
                            onClick = {
                                menu = false
                                onPick(entry)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** The width of the arrow part of the button. While recording the same room is left empty on both sides of Stop. */
private val ARROW_WIDTH = 58.dp
