package nl.elegast.app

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.AppearanceStore
import nl.elegast.app.ui.ElegastTheme
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.NoteMode

/**
 * The small floating chooser the arrow part of the 2 wide widget opens. A widget cannot hold a dropdown, so this transparent
 * screen draws one under the widget and closes at once. Picking a kind of note only stores it: the big part of the widget
 * then starts that kind.
 */
class WidgetChooserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The launcher says where the widget sits, so the chooser can open right under it.
        val anchor = intent.sourceBounds
        setContent {
            val appearance by AppearanceStore.get(this).state.collectAsStateWithLifecycle()
            ElegastTheme(appearance) {
                val chosen = remember { WidgetMode.get(this) }
                ModeChooser(
                    selected = chosen,
                    anchor = anchor,
                    onPick = { mode ->
                        WidgetMode.set(this, mode)
                        HomeWidgets.update(this, ElegastSource.get(this).recordingState.value)
                        finish()
                    },
                    onDismiss = ::finish,
                )
            }
        }
    }
}

/** The kinds of note a widget can start, with the pickable ones live and the others shown as not available yet. */
@Composable
internal fun ModeChooser(selected: NoteMode, anchor: Rect?, onPick: (NoteMode) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    Layout(
        content = {
            Column(
                Modifier
                    .width(220.dp)
                    .shadow(12.dp, shape)
                    .background(p.bg, shape)
                    .border(BorderStroke(1.dp, p.border), shape)
                    // A tap on the card, also on the disabled row, never reaches the dismissing area around it.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .padding(vertical = 4.dp),
            ) {
                listOf(NoteMode.NOTE, NoteMode.MEETING).forEach { mode ->
                    ChooserRow(mode, selected = mode == selected, available = mode in WidgetMode.pickable, onClick = { onPick(mode) })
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
private fun ChooserRow(mode: NoteMode, selected: Boolean, available: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (available) 1f else 0.55f)
            .then(if (available) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { disabled() })
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The same markers as the library: a rounded square for a note, a square for a meeting.
        Box(Modifier.size(10.dp).background(if (mode == NoteMode.MEETING) p.mark2 else p.mark1, if (mode == NoteMode.QUICK) CircleShape else RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f)) {
            Text(mode.label(), fontWeight = FontWeight.SemiBold)
            if (!available) Text("Not available yet", color = p.muted, style = MaterialTheme.typography.bodySmall)
        }
        if (selected) Icon(Icons.Check, "Selected", tint = p.accentText, modifier = Modifier.size(18.dp))
    }
}
