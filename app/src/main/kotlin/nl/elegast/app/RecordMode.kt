package nl.elegast.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import nl.elegast.core.Elegast
import nl.elegast.core.NoteMode

/**
 * The kinds of note the record button can start today. The meeting is listed in the menus, but cannot be chosen until it is
 * built: add it here when it is.
 */
val RECORDABLE_MODES = listOf(NoteMode.QUICK, NoteMode.NOTE)

/** What the big part of the record button does until the user picks another default action in the settings. */
val DEFAULT_MODE = NoteMode.QUICK

/** The name of a mode on the record button and in its menu. */
fun NoteMode.buttonLabel(): String = when (this) {
    NoteMode.QUICK -> "Quick note"
    NoteMode.NOTE -> "Note"
    NoteMode.MEETING -> "Meeting"
}

/** The setting "Default record action": the kind of note the big part of the record button starts. */
class DefaultActionStore(context: Context) {
    private val context = context.applicationContext
    private val prefs = context.getSharedPreferences("record", Context.MODE_PRIVATE)

    fun read(): NoteMode = prefs.getString("default_action", null)?.let(NoteMode::fromId)?.takeIf { it in RECORDABLE_MODES } ?: DEFAULT_MODE

    fun write(mode: NoteMode) {
        if (mode !in RECORDABLE_MODES) return
        prefs.edit().putString("default_action", mode.id).apply()
        // The wide widget shows the default action.
        HomeWidgets.update(context, ElegastSource.get(context).recordingState.value)
    }
}

/** The kind of note the big record button starts, for the widgets and the tile. */
fun defaultRecordAction(context: Context): NoteMode = DefaultActionStore(context).read()

/** The default action as screen state. Choosing one saves it. */
class DefaultAction(private val store: DefaultActionStore) {
    var mode by mutableStateOf(store.read())
        private set

    fun choose(next: NoteMode) {
        store.write(next)
        mode = store.read()
    }
}

@Composable
fun rememberDefaultAction(): DefaultAction {
    val context = LocalContext.current
    return remember { DefaultAction(DefaultActionStore(context)) }
}

/** The record button of a screen: the big part starts the default action, the menu starts one of the others. */
class RecordModes(val mode: NoteMode, private val toggles: Map<NoteMode, (Boolean) -> Boolean>) {
    /** Starts a note of the default action, or stops the running one. False when the tap was ignored. */
    fun toggle(recording: Boolean): Boolean = toggles.getValue(mode)(recording)

    /** Starts a note of [picked], once. False when the tap was ignored. */
    fun pick(picked: NoteMode): Boolean = toggles.getValue(picked)(false)
}

@Composable
fun rememberRecordModes(elegast: Elegast): RecordModes {
    val action = rememberDefaultAction()
    val toggles = RECORDABLE_MODES.associateWith { rememberRecordToggle(elegast, it) }
    return RecordModes(action.mode, toggles)
}
