package nl.elegast.core.internal

import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * One kept audio file. Only a deletable file may be removed: a note still waiting for transcription needs its audio.
 * [createdAtMillis] is the moment its age counts from: its recording, or the end of its newest reading when that is
 * later. An [edited] note was rewritten by hand and its audio is the way to check the text, so the age and size limits leave it.
 */
internal data class AudioFile(val id: String, val createdAtMillis: Long, val sizeBytes: Long, val deletable: Boolean, val edited: Boolean = false)

/**
 * One note of its own for the note limits, with its added parts counted in. [createdAtMillis] is the moment its age
 * counts from, as for [AudioFile]. Only a deletable note may be removed, see
 * [NotePipeline.notesOverLimits].
 */
internal data class StoredNote(val id: String, val createdAtMillis: Long, val sizeBytes: Long, val deletable: Boolean)

/**
 * The size of a note in the database, what the note size limit counts: the text of its paragraphs, its title and its
 * speaker names as UTF-8, and a fixed share for each row, which stands for the ids, times, paths and index entries next
 * to the text. Its audio files are not part of it.
 */
internal object NoteSize {
    /** A note row or the row of a part added to it. */
    const val ROW_BYTES = 200L
    const val PARAGRAPH_BYTES = 40L

    fun of(note: StoredNoteRow): Long =
        note.textBytes + note.rowCount * ROW_BYTES + note.paragraphs * PARAGRAPH_BYTES
}

internal object Retention {
    /**
     * The ids to delete, oldest first. A deletable file older than [oldestAllowedMillis] goes first, then the oldest
     * deletable files go until the total is within [maxTotalBytes]. A null limit means no limit. An edited file is
     * left by both limits, though it still counts in the total. With [keepNoAudio], the choice of no audio at all,
     * every deletable file goes.
     */
    fun select(files: List<AudioFile>, maxTotalBytes: Long?, oldestAllowedMillis: Long?, keepNoAudio: Boolean = false): List<String> {
        val oldestFirst = files.sortedBy { it.createdAtMillis }
        if (keepNoAudio) return oldestFirst.filter { it.deletable }.map { it.id }
        val doomed = LinkedHashSet<String>()
        if (oldestAllowedMillis != null) {
            oldestFirst.filter { it.limited && it.createdAtMillis < oldestAllowedMillis }.forEach { doomed.add(it.id) }
        }
        if (maxTotalBytes != null) {
            var total = oldestFirst.filter { it.id !in doomed }.sumOf { it.sizeBytes }
            for (file in oldestFirst) {
                if (total <= maxTotalBytes) break
                if (file.limited && doomed.add(file.id)) total -= file.sizeBytes
            }
        }
        return oldestFirst.filter { it.id in doomed }.map { it.id }
    }

    /**
     * The notes the note limits delete, oldest first, by the same rules as audio files: a deletable note older than
     * [oldestAllowedMillis] goes first, then the oldest deletable notes go until the total is within [maxTotalBytes]. A
     * note that is not deletable is never chosen, though its size still counts in the total.
     */
    fun selectNotes(notes: List<StoredNote>, maxTotalBytes: Long?, oldestAllowedMillis: Long?): List<String> =
        select(notes.map { AudioFile(it.id, it.createdAtMillis, it.sizeBytes, it.deletable) }, maxTotalBytes, oldestAllowedMillis)

    /** True when the age and size limits may remove this file. */
    private val AudioFile.limited: Boolean get() = deletable && !edited

    /** The size of the files at [paths] together. A missing file counts as empty. */
    fun totalBytes(paths: List<String>): Long = paths.sumOf { File(it).length() }

    /** The moment [months] calendar months before [nowMillis]. */
    fun cutoff(nowMillis: Long, months: Int, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).minusMonths(months.toLong()).toInstant().toEpochMilli()
}
