package nl.elegast.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode

/** The kinds of note the record button can start today. A meeting is listed in the menu, but not built yet. */
val RECORDABLE_MODES = listOf(NoteMode.QUICK, NoteMode.NOTE)

/** The mode of the big part before anything was chosen: a note that asks for tags, as the button always did. */
val DEFAULT_MODE = NoteMode.NOTE

/** What the record button menu says under the name of a mode. */
fun NoteMode.menuHint(): String = when (this) {
    NoteMode.QUICK -> "Saves and closes"
    NoteMode.NOTE -> "Asks for tags"
    NoteMode.MEETING -> "Not available yet"
}

/** The name of a mode on the record button and in its menu. */
fun NoteMode.buttonLabel(): String = when (this) {
    NoteMode.QUICK -> "Quick note"
    NoteMode.NOTE -> "Note"
    NoteMode.MEETING -> "Meeting"
}

/** Remembers which kind of note the big part of the record button starts: the last one that was started from the menu. */
class LastModeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("record", Context.MODE_PRIVATE)

    fun read(): NoteMode = prefs.getString("last_mode", null)?.let(NoteMode::fromId)?.takeIf { it in RECORDABLE_MODES } ?: DEFAULT_MODE

    fun write(mode: NoteMode) {
        if (mode in RECORDABLE_MODES) prefs.edit().putString("last_mode", mode.id).apply()
    }
}

/** The mode of the record button as screen state. Choosing a mode saves it. */
class LastMode(private val store: LastModeStore) {
    var mode by mutableStateOf(store.read())
        private set

    fun choose(next: NoteMode) {
        mode = next
        store.write(next)
    }
}

@Composable
fun rememberLastMode(): LastMode {
    val context = LocalContext.current
    return remember { LastMode(LastModeStore(context)) }
}

/** The record button of a screen: the last used mode, the start and stop of the big part and the start of a mode chosen in the menu. */
class RecordModes(private val last: LastMode, private val toggles: Map<NoteMode, (Boolean) -> Boolean>) {
    val mode: NoteMode get() = last.mode

    /** Starts a note of the last used mode, or stops the running one. False when the tap was ignored. */
    fun toggle(recording: Boolean): Boolean = toggles.getValue(last.mode)(recording)

    /** Starts a note of [picked] and makes it the last used mode. False when the tap was ignored. */
    fun pick(picked: NoteMode): Boolean {
        last.choose(picked)
        return toggles.getValue(picked)(false)
    }
}

@Composable
fun rememberRecordModes(elegast: Elegast): RecordModes {
    val last = rememberLastMode()
    val toggles = RECORDABLE_MODES.associateWith { rememberRecordToggle(elegast, it) }
    return RecordModes(last, toggles)
}
