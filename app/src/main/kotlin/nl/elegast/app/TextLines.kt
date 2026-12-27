package nl.elegast.app

import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.elegast.app.ui.LocalPalette

/** The look of the time stamp in front of a line: small, bold and with digits of one width, so the stamps line up. */
@Composable
internal fun stampStyle(size: TextUnit = 11.5.sp): TextStyle =
    TextStyle(color = LocalPalette.current.muted, fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, fontFeatureSettings = "tnum")

/** The width of the widest stamp shaped like [longest], so every line of a note starts its words at the same place. */
@Composable
internal fun stampWidth(longest: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val shape = longest.map { if (it.isDigit()) '0' else it }.joinToString("")
    return remember(shape, style, density) { with(density) { measurer.measure(shape, style).size.width.toDp() } }
}

/** One line of a note: its time stamp, then its words, the two on one baseline. */
@Composable
internal fun StampedLine(
    stamp: String,
    text: AnnotatedString,
    stampStyle: TextStyle,
    stampWidth: Dp,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(STAMP_GAP)) {
        Text(stamp, Modifier.width(stampWidth).alignByBaseline(), style = stampStyle, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
        Text(text, Modifier.weight(1f).alignByBaseline(), style = textStyle)
    }
}

/** The space between a time stamp and the words of its line. */
internal val STAMP_GAP = 10.dp

/** The time stamp of a line [ms] into its note, as m:ss, or h:mm:ss in a note of an hour or more ([withHours]). */
internal fun lineStamp(ms: Long, withHours: Boolean = false): String {
    val total = ms.coerceAtLeast(0) / 1000
    return if (withHours || total >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60)
    }
}
