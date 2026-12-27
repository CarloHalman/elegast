package nl.elegast.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.ellipsis
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState

/**
 * The two start buttons above the library shelf, together 396 by 77 dp with 24 dp at the sides, as wide as the screen
 * allows. Meeting is on the left and Note on the right, where the thumb is, 12 dp apart. Each is a leaf, the same leaf
 * twice: a large rounding at the top left and bottom right, a small one at the other two corners. While a note records,
 * one Stop button takes the place of both: the gap and the inner corners fill in, so the outer corners never move.
 */
@Composable
fun RecordButtons(state: RecordingState, onStart: (NoteMode) -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val recording = state != RecordingState.Idle
    // Both are read only while drawing, so the change redraws the leaves without building the buttons again.
    val joined = animateFloatAsState(if (recording) 1f else 0f, tween(LEAF_MS), label = "joined")
    val fill = animateColorAsState(if (recording) p.rec else p.accent, tween(LEAF_MS), label = "fill")
    Box(modifier.fillMaxWidth().padding(top = 12.dp, bottom = RECORD_BOTTOM_MARGIN)) {
        Box(Modifier.recordWidth().height(RECORD_BUTTON_HEIGHT).drawBehind { drawLeaves(joined.value, fill.value) }) {
            Crossfade(recording, Modifier.fillMaxSize(), tween(LEAF_MS), label = "buttons") { stop ->
                if (stop) {
                    RecordButton(
                        Icons.Stop, stringResource(R.string.action_stop), p.onRec,
                        Modifier.fillMaxSize().testTag("record stop"), stringResource(R.string.record_stop_recording), onStop,
                    )
                } else {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(LEAF_GAP)) {
                        RecordButton(
                            Icons.Users, stringResource(NoteMode.MEETING.buttonLabel()), p.onAccent,
                            Modifier.weight(1f).fillMaxHeight().testTag("record meeting"), null,
                        ) { onStart(NoteMode.MEETING) }
                        RecordButton(
                            Icons.Mic, stringResource(NoteMode.NOTE.buttonLabel()), p.onAccent,
                            Modifier.weight(1f).fillMaxHeight().testTag("record note"), null,
                        ) { onStart(NoteMode.NOTE) }
                    }
                }
            }
        }
    }
}

/**
 * The two leaves, drawn [joined] from apart (0) to one Stop button (1). The gap closes and the four inner corners
 * square off, so at 1 the two halves make one shape with the outer corners of the leaves.
 */
private fun DrawScope.drawLeaves(joined: Float, color: Color) {
    val open = 1f - joined
    val big = CornerRadius(LEAF_BIG.toPx())
    val small = CornerRadius(LEAF_SMALL.toPx())
    val half = (size.width - LEAF_GAP.toPx() * open) / 2
    // Once joined the left half reaches one pixel past the middle, so no seam shows where the two meet.
    val left = RoundRect(0f, 0f, half + joined, size.height, big, small * open, big * open, small)
    val right = RoundRect(size.width - half, 0f, size.width, size.height, big * open, small, big, small * open)
    val path = Path().apply {
        addRoundRect(left)
        addRoundRect(right)
    }
    drawPath(path, color)
}

@Composable
private fun RecordButton(icon: ImageVector, label: String, on: Color, modifier: Modifier, clickLabel: String?, onClick: () -> Unit) {
    Row(
        modifier
            .clip(LEAF_SHAPE)
            .clickable(role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = on, modifier = Modifier.size(26.dp))
        Text(label, color = on, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = ellipsis)
    }
}

/** The height of the record buttons. */
internal val RECORD_BUTTON_HEIGHT = 77.dp

/** The space between the two start buttons. */
internal val LEAF_GAP = 12.dp

/** The large rounding of a leaf, at its top left and bottom right, as on the 2 wide widget. */
private val LEAF_BIG = 44.dp

/** The small rounding of a leaf, at its top right and bottom left. */
private val LEAF_SMALL = 22.dp

/** The leaf, also the outline of the Stop button. It does not turn with the writing direction, like the drawn leaves. */
private val LEAF_SHAPE = AbsoluteRoundedCornerShape(topLeft = LEAF_BIG, topRight = LEAF_SMALL, bottomRight = LEAF_BIG, bottomLeft = LEAF_SMALL)

/** How long the buttons take to join into Stop or to part again. */
private const val LEAF_MS = 220
