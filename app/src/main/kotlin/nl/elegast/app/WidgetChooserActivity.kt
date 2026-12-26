package nl.elegast.app

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import androidx.compose.ui.res.stringResource

/**
 * The small floating chooser the arrow part of the 2 wide widget opens. A widget cannot hold a dropdown, so this transparent
 * screen draws one under the widget and closes at once. Picking a kind of note starts that note at once, through the
 * transparent [QuickNoteActivity], which also asks for the microphone permission. A note that already runs is left alone.
 */
class WidgetChooserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The launcher says where the widget sits, so the chooser can open right under it.
        val anchor = intent.sourceBounds
        // The big part of the widget starts the default action, so the chooser offers the other kinds.
        val modes = chooserModes(defaultRecordAction(this))
        setContent {
            val appearance by AppearanceStore.get(this).state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                ModeChooser(
                    anchor = anchor,
                    modes = modes,
                    onPick = { mode ->
                        if (mode in WIDGET_PICKABLE_MODES && ElegastSource.get(this).recordingState.value == RecordingState.Idle) {
                            startActivity(
                                Intent(this, QuickNoteActivity::class.java)
                                    .putExtra(QuickNoteActivity.EXTRA_SHOWN_RECORDING, false)
                                    .putExtra(QuickNoteActivity.EXTRA_MODE, mode.id),
                            )
                        }
                        finish()
                    },
                    onDismiss = ::finish,
                )
            }
        }
    }
}

/** The kinds of note a widget can start: the pickable ones live, the others greyed out and without a tap. */
@Composable
internal fun ModeChooser(anchor: Rect?, modes: List<NoteMode>, onPick: (NoteMode) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    Layout(
        content = {
            Column(
                Modifier
                    .width(280.dp)
                    .shadow(12.dp, shape)
                    .background(p.bg, shape)
                    .border(BorderStroke(1.dp, p.border), shape)
                    // A tap on the card, also on the disabled row, never reaches the dismissing area around it.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .padding(vertical = 6.dp),
            ) {
                modes.forEach { mode ->
                    ChooserRow(mode, available = mode in WIDGET_PICKABLE_MODES, onClick = { onPick(mode) })
                }
            }
        },
        // The empty space around the card dismisses the chooser.
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) { measurables, constraints ->
        val card = measurables.single().measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // Under the widget, or above it when there is no room, and kept inside the screen. Without a position it sits in the middle.
        val x = if (anchor == null) (width - card.width) / 2 else anchor.left.coerceIn(gap, (width - card.width - gap).coerceAtLeast(gap))
        val y = when {
            anchor == null -> (height - card.height) / 2
            anchor.bottom + gap + card.height <= height -> anchor.bottom + gap
            else -> (anchor.top - gap - card.height).coerceAtLeast(gap)
        }
        layout(width, height) { card.place(x, y) }
    }
}

@Composable
private fun ChooserRow(mode: NoteMode, available: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val notAvailable = stringResource(R.string.widget_not_available)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .alpha(if (available) 1f else 0.55f)
            .then(
                if (available) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier.semantics { disabled(); stateDescription = notAvailable },
            )
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The same markers as the library: a rounded square for a note, a square for a meeting.
        Box(Modifier.size(14.dp).background(if (mode == NoteMode.MEETING) p.mark2 else p.mark1, if (mode == NoteMode.QUICK) CircleShape else RoundedCornerShape(2.dp)))
        Text(stringResource(mode.buttonLabel()), fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
    }
}

/** The kinds of note the chooser lists: every kind except the one the big part of the widget starts. */
internal fun chooserModes(default: NoteMode): List<NoteMode> = NoteMode.entries.filter { it != default }
