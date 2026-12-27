package nl.elegast.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.elegast.app.ui.Divider
import nl.elegast.app.ui.HerbField
import nl.elegast.app.ui.herbSpace
import nl.elegast.app.ui.rememberHerbSpace
import nl.elegast.app.ui.Icons
import nl.elegast.app.ui.IconBtn
import nl.elegast.app.ui.LocalPalette
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode
import nl.elegast.core.RecordingState
import nl.elegast.core.StartResult
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes

/** Starts a note of [mode] and tells the user why when it did not start. A missing microphone permission is left to the caller. */
fun startNote(context: Context, elegast: Elegast, mode: NoteMode): StartResult {
    val result = elegast.start(mode)
    startProblem(result)?.let { Toast.makeText(context, context.getString(it), Toast.LENGTH_LONG).show() }
    return result
}

/** What to tell the user when a note did not start, or null when there is nothing to say. */
@StringRes
internal fun startProblem(result: StartResult): Int? = when (result) {
    StartResult.NOT_ALLOWED -> R.string.record_start_failed
    StartResult.STORAGE_FULL -> R.string.record_storage_full
    else -> null
}

/** True while the microphone permission is missing. It is the only permission a note asks for at run time. */
fun microphoneMissing(granted: (String) -> Boolean): Boolean = !granted(Manifest.permission.RECORD_AUDIO)

/** Runs [start] at once when the microphone permission is held, else calls [askPermission] first. */
fun startOrAsk(context: Context, askPermission: () -> Unit, start: () -> Unit) {
    if (microphoneMissing { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) askPermission() else start()
}

/** Starts a note of a mode or stops the running one. A second tap right after the first does nothing, and then it gives false. */
class RecordControl(private val tap: (NoteMode?) -> Boolean) {
    fun start(mode: NoteMode): Boolean = tap(mode)

    fun stop(): Boolean = tap(null)
}

/**
 * The record control of a screen. Without the microphone permission a start asks for it, and the note starts once it is
 * granted. A stopped note is saved and shows in the library.
 */
@Composable
fun rememberRecordControl(elegast: Elegast): RecordControl {
    val context = LocalContext.current
    // The kind of note that waits for the permission answer; kept when the screen is made again meanwhile.
    var asking by rememberSaveable { mutableStateOf(NoteMode.NOTE) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startNote(context, elegast, asking)
    }
    val guard = remember { TapGuard() }
    return remember(elegast) {
        RecordControl tap@{ mode ->
            if (!guard.accept(SystemClock.uptimeMillis())) return@tap false
            if (mode == null) {
                elegast.stop()
            } else {
                startOrAsk(context, {
                    asking = mode
                    ask.launch(Manifest.permission.RECORD_AUDIO)
                }) { startNote(context, elegast, mode) }
            }
            true
        }
    }
}

/** The main screen: the live words at the top, a small waveform with the timer, and the two start buttons above the library. */
@Composable
fun RecordScreen(elegast: Elegast, onLibrary: () -> Unit, onSettings: () -> Unit, onOpenNote: (String) -> Unit = {}, onModels: () -> Unit = onSettings) {
    val recording by elegast.recordingState.collectAsStateWithLifecycle()
    val control = rememberRecordControl(elegast)

    val herbSpace = rememberHerbSpace()
    Box(Modifier.fillMaxSize()) {
        HerbField(herbSpace, recording is RecordingState.Recording)
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                LastNoteLink(elegast, onOpenNote, Modifier.weight(1f))
                IconBtn(Icons.Sliders, stringResource(R.string.record_settings), onSettings)
            }
            // The live words, the voice bars and the buttons share one column: the same left and right edges.
            LiveTranscript(elegast, recording, Modifier.weight(1f).herbSpace(herbSpace).recordWidth().testTag("live words"), onModels)
            Meter(elegast, recording)
            RecordButtons(recording, { val _ = control.start(it) }, { val _ = control.stop() })
            LibraryShelf(onLibrary)
        }
    }
}

/**
 * The library button as the shelf at the bottom of the screen: a bar over the full width and down to the bottom edge, with the
 * navigation bar below it, drawn as part of the bottom section. The record buttons sit above it.
 */
@Composable
private fun LibraryShelf(onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().background(p.surface).navigationBarsPadding().testTag("library-shelf")) {
        Divider()
        Row(
            Modifier
                .fillMaxWidth()
                .height(SHELF_HEIGHT - 1.dp)
                .clickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Library, null, tint = p.text, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.record_library), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The live words, the meter and the record buttons are 396 dp wide with 24 dp at the sides, or as wide as the screen allows. */
internal fun Modifier.recordWidth(): Modifier =
    fillMaxWidth().padding(horizontal = RECORD_SIDE_MARGIN).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 396.dp).fillMaxWidth()

/** The space left and right of the live words, the voice bar and the record buttons. */
internal val RECORD_SIDE_MARGIN = 24.dp

/** The height of the library shelf, its top line included. */
internal val SHELF_HEIGHT = 56.dp

/** The space between the record buttons and what is below them. */
internal val RECORD_BOTTOM_MARGIN = 16.dp
