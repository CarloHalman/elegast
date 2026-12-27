package nl.elegast.app

import android.content.Context
import nl.elegast.core.NoteMode
import androidx.annotation.StringRes

/** The name of a mode on the record buttons and in the widget chooser. */
@StringRes
fun NoteMode.buttonLabel(): Int = when (this) {
    NoteMode.NOTE -> R.string.mode_note
    NoteMode.MEETING -> R.string.mode_meeting
}

/** What the record screen keeps in the "record" preferences: the note opened last. */
class RecordPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("record", Context.MODE_PRIVATE)

    val openedId: String? get() = prefs.getString("opened_note", null)
    val openedAtMillis: Long get() = prefs.getLong("opened_at", 0L)

    /** Remembers the note the user opened last, so the record screen can lead back to it. */
    fun opened(id: String) {
        prefs.edit().putString("opened_note", id).putLong("opened_at", AppClock.now()).apply()
    }
}
