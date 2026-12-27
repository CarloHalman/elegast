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
import androidx.annotation.StringRes

/** What the big part of the record button does until the user picks another default action in the settings. */
val DEFAULT_MODE = NoteMode.QUICK

/** The name of a mode on the record button and in its menu. */
@StringRes
fun NoteMode.buttonLabel(): Int = when (this) {
    NoteMode.QUICK -> R.string.mode_quick_note
    NoteMode.NOTE -> R.string.mode_note
    NoteMode.MEETING -> R.string.mode_meeting
}

/** What the record screen keeps in the "record" preferences: the default action and the note opened last. */
class RecordPrefs(context: Context) {
    private val context = context.applicationContext
    private val prefs = context.getSharedPreferences("record", Context.MODE_PRIVATE)

    /** The setting "Default record action": the kind of note the big part of the record button starts, also for the widgets and the tile. */
    var defaultAction: NoteMode
        get() = prefs.getString("default_action", null)?.let(NoteMode::fromId) ?: DEFAULT_MODE
        set(mode) {
            prefs.edit().putString("default_action", mode.id).apply()
            // The wide widget shows the default action.
            HomeWidgets.update(context, ElegastSource.get(context).recordingState.value)
        }

    val openedId: String? get() = prefs.getString("opened_note", null)
    val openedAtMillis: Long get() = prefs.getLong("opened_at", 0L)

    /** Remembers the note the user opened last, so the record screen can lead back to it. */
    fun opened(id: String) {
        prefs.edit().putString("opened_note", id).putLong("opened_at", AppClock.now()).apply()
    }
}

/** The default action as screen state. Choosing one saves it. */
class DefaultAction(private val prefs: RecordPrefs) {
    var mode by mutableStateOf(prefs.defaultAction)
        private set

    fun choose(next: NoteMode) {
        prefs.defaultAction = next
        mode = next
    }
}

@Composable
fun rememberDefaultAction(): DefaultAction {
    val context = LocalContext.current
    return remember { DefaultAction(RecordPrefs(context)) }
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
    val toggles = NoteMode.entries.associateWith { rememberRecordToggle(elegast, it) }
    return RecordModes(action.mode, toggles)
}
