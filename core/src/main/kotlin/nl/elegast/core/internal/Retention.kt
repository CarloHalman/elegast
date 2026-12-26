package nl.elegast.core.internal

import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * One kept audio file. Only a deletable file may be removed: a note still waiting for transcription needs its audio.
 * An [edited] note was rewritten by hand and its audio is the way to check the text, so the age and size limits leave it.
 */
internal data class AudioFile(val id: String, val createdAtMillis: Long, val sizeBytes: Long, val deletable: Boolean, val edited: Boolean = false)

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

    /** True when the age and size limits may remove this file. */
    private val AudioFile.limited: Boolean get() = deletable && !edited

    /** The size of the files at [paths] together. A missing file counts as empty. */
    fun totalBytes(paths: List<String>): Long = paths.sumOf { File(it).length() }

    /** The moment [months] calendar months before [nowMillis]. */
    fun cutoff(nowMillis: Long, months: Int, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).minusMonths(months.toLong()).toInstant().toEpochMilli()
}
