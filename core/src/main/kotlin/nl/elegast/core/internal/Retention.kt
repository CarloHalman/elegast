package nl.elegast.core.internal

import java.io.File
import java.time.Instant
import java.time.ZoneId

/** One kept audio file. Only a deletable file may be removed: a note still waiting for transcription needs its audio. */
internal data class AudioFile(val id: String, val createdAtMillis: Long, val sizeBytes: Long, val deletable: Boolean)

internal object Retention {
    /**
     * The ids to delete, oldest first. A deletable file older than [oldestAllowedMillis] goes first, then the oldest
     * deletable files go until the total is within [maxTotalBytes]. A null limit means no limit. With [keepNoAudio]
     * every deletable file goes.
     */
    fun select(files: List<AudioFile>, maxTotalBytes: Long?, oldestAllowedMillis: Long?, keepNoAudio: Boolean = false): List<String> {
        val oldestFirst = files.sortedBy { it.createdAtMillis }
        if (keepNoAudio) return oldestFirst.filter { it.deletable }.map { it.id }
        val doomed = LinkedHashSet<String>()
        if (oldestAllowedMillis != null) {
            oldestFirst.filter { it.deletable && it.createdAtMillis < oldestAllowedMillis }.forEach { doomed.add(it.id) }
        }
        if (maxTotalBytes != null) {
            var total = oldestFirst.filter { it.id !in doomed }.sumOf { it.sizeBytes }
            for (file in oldestFirst) {
                if (total <= maxTotalBytes) break
                if (file.deletable && doomed.add(file.id)) total -= file.sizeBytes
            }
        }
        return oldestFirst.filter { it.id in doomed }.map { it.id }
    }

    /** The size of the files at [paths] together. A missing file counts as empty. */
    fun totalBytes(paths: List<String>): Long = paths.sumOf { File(it).length() }

    /** The moment [months] calendar months before [nowMillis]. */
    fun cutoff(nowMillis: Long, months: Int, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).minusMonths(months.toLong()).toInstant().toEpochMilli()
}
