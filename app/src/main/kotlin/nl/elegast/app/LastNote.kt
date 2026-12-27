package nl.elegast.app

import nl.elegast.core.NoteStatus
import nl.elegast.core.NoteSummary

/**
 * The note the record screen links to: the note made last, or the note opened last when that happened after it. A note that
 * is still being recorded is not offered. Null when there is no note.
 */
internal fun lastNote(notes: List<NoteSummary>, openedId: String?, openedAtMillis: Long): NoteSummary? {
    val newest = notes.filter { it.status != NoteStatus.RECORDING }.maxByOrNull { it.createdAtMillis }
    val opened = notes.firstOrNull { it.id == openedId && it.status != NoteStatus.RECORDING }
    return if (opened != null && (newest == null || openedAtMillis >= newest.createdAtMillis)) opened else newest
}
