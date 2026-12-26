package nl.elegast.app

import android.content.Context
import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary

/** Remembers the note the user opened last, so the record screen can lead back to it. */
internal class LastNoteStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("record", Context.MODE_PRIVATE)

    val openedId: String? get() = prefs.getString("opened_note", null)
    val openedAtMillis: Long get() = prefs.getLong("opened_at", 0L)

    fun opened(id: String) {
        prefs.edit().putString("opened_note", id).putLong("opened_at", AppClock.now()).apply()
    }
}

/**
 * The note the record screen links to: the note made last, or the note opened last when that happened after it. A note that
 * is still being recorded is not offered. Null when there is no note.
 */
internal fun lastNote(notes: List<NoteSummary>, openedId: String?, openedAtMillis: Long): NoteSummary? {
    val newest = notes.filter { it.status != NoteStatus.RECORDING }.maxByOrNull { it.createdAtMillis }
    val opened = notes.firstOrNull { it.id == openedId && it.status != NoteStatus.RECORDING }
    return if (opened != null && (newest == null || openedAtMillis >= newest.createdAtMillis)) opened else newest
}
