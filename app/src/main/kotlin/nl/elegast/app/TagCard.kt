package nl.elegast.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.ElegastButton
import nl.elegast.app.ui.ElegastChip
import nl.elegast.app.ui.Field
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.Elegast
import nl.elegast.core.Tag
import nl.elegast.core.TagSaveFailure
import nl.elegast.app.ui.LocalMetrics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/**
 * The tag step as a card in the middle of a dimmed screen, for a note stopped from a widget or the tile: the home screen
 * stays behind it. The same step as the full screen one: typed and spoken tags, tags to tick, OK, and it closes by itself
 * after 5 seconds without a touch; the first touch stops the countdown for good. Nothing is lost when it closes: what was typed or ticked is saved.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagCardScreen(elegast: Elegast, noteId: String) {
    val p = LocalPalette.current
    // Null until the tags are loaded: the card then holds the room of one row of tags and does not say that there are none.
    val tags by remember { elegast.tags() }.collectAsStateWithLifecycle<List<Tag>?>(null)
    val note by remember(noteId) { elegast.note(noteId) }.collectAsStateWithLifecycle(null)
    val step = rememberTagStep(elegast, noteId)
    val session = step.session
    val shape = RoundedCornerShape(24.dp)
    // The dim behind the card swallows touches: a stray tap must not lose the tags, only OK, back or the countdown close the card.
    Box(
        Modifier
            .fillMaxSize()
            .background(p.scrim)
            .keepsTagStepOpen(session)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 26.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .shadow(16.dp, shape)
                .background(p.bg, shape)
                .border(BorderStroke(1.dp, p.border), shape)
                // With the keyboard open the card is higher than the room left: it scrolls, so OK stays reachable.
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // As high as the countdown ring, so the card keeps its height when the first touch removes the ring.
            Row(Modifier.heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.tagstep_title), Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                note?.let { ModeMark(it.summary.mode) }
                if (!session.interacted) {
                    Text(stringResource(R.string.tagstep_closes, step.secondsLeft), color = p.muted, style = MaterialTheme.typography.bodySmall)
                    Countdown(step.secondsLeft / (TagStepSession.AUTO_CLOSE_MS / 1000f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(
                    session.typed,
                    { session.type(it, AppClock.now()) },
                    Modifier.weight(1f),
                    placeholder = stringResource(R.string.tagstep_placeholder),
                    onDone = { step.save() },
                )
                MicButton(step.speaking, step::toggleSpeaking)
            }
            step.message?.let { Text(it, color = p.mark2, style = MaterialTheme.typography.bodySmall) }
            val loaded = tags
            if (loaded.isNullOrEmpty()) {
                Box(Modifier.heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
                    if (loaded != null) Text(stringResource(R.string.tagstep_empty), color = p.muted, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                // A long list scrolls inside the card, so the card never grows past the screen.
                Box(Modifier.heightIn(min = 36.dp, max = 168.dp).verticalScroll(rememberScrollState())) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        loaded.forEach { tag ->
                            ElegastChip(tag.label, tag.id in session.picked, { session.toggle(tag.id, AppClock.now()) })
                        }
                    }
                }
            }
            ElegastButton(stringResource(R.string.action_ok), { step.save() }, Modifier.fillMaxWidth(), enabled = step.speaking == Speaking.IDLE)
        }
    }
}

/**
 * What the user sees when the tags of a note could not be saved, such as on a full storage: the core closed the tag step
 * and keeps the entry, so this shows what was entered and why it failed, with Retry and Dismiss. With several notes it
 * shows the first and how many more wait: Retry saves them all, Dismiss gives up on the one shown. It is empty while there
 * is no failure, and [hide] can leave out those the screen should not show.
 */
@Composable
fun TagSaveFailureNotice(elegast: Elegast, modifier: Modifier = Modifier, hide: (TagSaveFailure) -> Boolean = { false }) {
    val failures by elegast.tagSaveFailures.collectAsStateWithLifecycle()
    val shown = failures.filterNot(hide)
    shown.firstOrNull()?.let { TagSaveFailureCard(it, elegast::retryTagSave, { elegast.dismissTagSaveFailure(it.noteId) }, modifier, more = shown.size - 1) }
}

@Composable
internal fun TagSaveFailureCard(failure: TagSaveFailure, onRetry: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, more: Int = 0) {
    val p = LocalPalette.current
    val m = LocalMetrics.current
    Column(
        modifier
            .fillMaxWidth()
            .background(p.bg, m.boxShape)
            .border(BorderStroke(1.dp, p.border), m.boxShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.tagfail_title), fontWeight = FontWeight.SemiBold)
        if (failure.typed.isNotBlank()) Text(stringResource(R.string.tagfail_entry, failure.typed.trim()), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.tagfail_reason, failure.reason), color = p.mark2, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.tagfail_note), color = p.muted, style = MaterialTheme.typography.bodySmall)
        if (more > 0) Text(pluralStringResource(R.plurals.tagfail_more, more, more), color = p.muted, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ElegastButton(stringResource(R.string.tagfail_retry), onRetry, Modifier.weight(1f))
            ElegastButton(stringResource(R.string.tagfail_dismiss), onDismiss, Modifier.weight(1f), ghost = true)
        }
    }
}

/** The failure card in the middle of the dimmed screen of the widget activity, in the place of the tag card. */
@Composable
fun TagSaveFailureScreen(elegast: Elegast, hide: (TagSaveFailure) -> Boolean = { false }) {
    val failures by elegast.tagSaveFailures.collectAsStateWithLifecycle()
    val waiting = failures.filterNot(hide)
    val shown = waiting.firstOrNull() ?: return
    Box(
        Modifier.fillMaxSize().background(LocalPalette.current.scrim).statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        TagSaveFailureCard(
            shown, elegast::retryTagSave, { elegast.dismissTagSaveFailure(shown.noteId) },
            Modifier.widthIn(max = 420.dp).shadow(16.dp, LocalMetrics.current.boxShape), more = waiting.size - 1,
        )
    }
}
