package nl.elegast.app

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.app.ui.clock
import androidx.compose.ui.res.stringResource

/**
 * The bar under the note while more is recorded into it: orange, with a stop square, the words and the time, so it never
 * leans on the colour alone. A tap stops the recording, and its words are added once read.
 */
/** How often the time of a note that is being added to is redrawn. */
private const val ADDING_CLOCK_TICK_MS = 500L

@Composable
internal fun AddingBar(startedAtMillis: Long, onStop: () -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    var now by remember { mutableLongStateOf(AppClock.now()) }
    LaunchedEffect(startedAtMillis) {
        while (true) {
            now = AppClock.now()
            delay(ADDING_CLOCK_TICK_MS)
        }
    }
    val stopLabel = stringResource(R.string.note_stop_adding)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = m.d(16), vertical = 8.dp)
            .clip(m.partShape)
            .background(p.rec)
            .clickable(role = Role.Button, onClickLabel = stopLabel, onClick = onStop)
            .semantics { contentDescription = stopLabel }
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Stop, null, tint = p.onRec, modifier = Modifier.size(22.dp))
        Text(stringResource(R.string.note_adding_now), Modifier.weight(1f), color = p.onRec, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(clock((now - startedAtMillis).coerceAtLeast(0)), color = p.onRec, fontWeight = FontWeight.SemiBold, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), maxLines = 1)
    }
}
