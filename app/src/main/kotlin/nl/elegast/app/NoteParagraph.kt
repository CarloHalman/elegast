package nl.elegast.app

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.elegast.app.ui.LocalMetrics
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.NoteStatus
import nl.elegast.core.Segment
import androidx.compose.ui.res.stringResource

/** How far the frame of a paragraph lies around its text, the same whether it is read or edited. */
internal val PARAGRAPH_INSET = 10.dp
internal val PARAGRAPH_PAD = 6.dp

/** The states in which a note still waits for its words. */
internal val WAITING = setOf(NoteStatus.RECORDING, NoteStatus.PENDING, NoteStatus.TRANSCRIBING)

/**
 * A thin header with the speaker when known, then the text as lines, each with its own time stamp (see
 * [Segment.lines]). With a [draft] the text is a field instead, and an empty field removes the paragraph when the edit
 * is saved. The field has the font, line height and inset of the text it replaces and starts where the words start, so
 * the first words stay where they were and only a frame appears.
 */
@Composable
internal fun Paragraph(segment: Segment, withHours: Boolean, draft: String?, onDraft: (String) -> Unit) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    val style = LocalTextStyle.current.copy(lineHeight = 22.sp)
    val stamp = stampStyle()
    val stampWidth = stampWidth(if (withHours) "0:00:00" else "00:00", stamp)
    Column {
        Row(Modifier.padding(horizontal = PARAGRAPH_INSET), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            segment.speaker?.let { speaker ->
                Row(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(p.surface).padding(horizontal = 8.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Odd and even speakers have different dots, a circle and a rounded square, so two voices differ without the colour.
                    val odd = segment.speakerNumber?.let { it % 2 == 1 } ?: true
                    Box(Modifier.size(9.dp).background(if (odd) p.mark1 else p.mark2, if (odd) CircleShape else RoundedCornerShape(2.dp)))
                    Text(speakerLabel(segment), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Box(Modifier.weight(1f).height(1.dp).background(p.border))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .border(BorderStroke(1.5.dp, if (draft != null) p.border else Color.Transparent), m.partShape)
                .padding(horizontal = PARAGRAPH_INSET, vertical = PARAGRAPH_PAD),
        ) {
            if (draft != null) {
                val placeholder = stringResource(R.string.note_empty_paragraph)
                BasicTextField(
                    value = draft,
                    onValueChange = onDraft,
                    modifier = Modifier.fillMaxWidth().padding(start = stampWidth + STAMP_GAP),
                    textStyle = style.copy(color = p.text),
                    cursorBrush = SolidColor(p.accentText),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) Text(placeholder, color = p.muted, style = style)
                            inner()
                        }
                    },
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    segment.lines.forEach { line ->
                        StampedLine(lineStamp(line.startMs, withHours), AnnotatedString(line.text), stamp, stampWidth, style)
                    }
                }
            }
        }
    }
}

/** The core gives a number for its speakers. The screen writes the name in the language of the phone. */
@Composable
private fun speakerLabel(segment: Segment): String =
    segment.speakerNumber?.let { stringResource(R.string.speaker_label, it) } ?: segment.speaker.orEmpty()
