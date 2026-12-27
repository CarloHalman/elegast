package nl.elegast.core.internal

import java.time.LocalDate
import nl.elegast.core.NoteFilter

internal data class BuiltQuery(val sql: String, val args: List<Any>)

internal object SearchQuery {
    /** The clock time a note was made at, as epoch milliseconds of that time in UTC. */
    private const val LOCAL_TIME = "(created_at + utc_offset_seconds * 1000)"

    private fun startOfDay(day: LocalDate): Long = day.toEpochDay() * 86_400_000L

    /**
     * One FTS match term per word the user typed, each matching words that start with it. A word keeps the accent marks
     * written as characters of their own. Characters with a meaning in the FTS syntax are dropped.
     */
    fun matchTerms(query: String): List<String> =
        Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*").findAll(query).map { "\"${it.value}*\"" }.toList()

    /** The SQL for the note list: newest first, narrowed by the words, the date range, the mode, the tags and the language. */
    fun notes(query: String, filter: NoteFilter): BuiltQuery {
        // A recording added to a note is no note of its own: its words are in the segments of that note.
        val where = arrayListOf("append_to IS NULL")
        val args = ArrayList<Any>()
        // Each word is matched on its own, so the words of one search may sit in different lines of a note.
        for (term in matchTerms(query)) {
            where.add("id IN (SELECT segments.note_id FROM segments JOIN segments_fts ON segments_fts.rowid = segments.id WHERE segments_fts MATCH ?)")
            args.add(term)
        }
        filter.fromDate?.let {
            where.add("$LOCAL_TIME >= ?")
            args.add(startOfDay(it))
        }
        filter.toDate?.let {
            where.add("$LOCAL_TIME < ?")
            args.add(startOfDay(it.plusDays(1)))
        }
        filter.mode?.let {
            where.add("mode = ?")
            args.add(it.id)
        }
        if (filter.tagIds.isNotEmpty()) {
            where.add("id IN (SELECT note_id FROM note_tags WHERE tag_id IN (${filter.tagIds.joinToString(",") { "?" }}))")
            args.addAll(filter.tagIds)
        }
        filter.language?.let {
            where.add("language = ?")
            args.add(it)
        }
        if (filter.modes.isNotEmpty()) {
            where.add("mode IN (${filter.modes.joinToString(",") { "?" }})")
            args.addAll(filter.modes.map { it.id })
        }
        if (filter.languages.isNotEmpty()) {
            where.add("language IN (${filter.languages.joinToString(",") { "?" }})")
            args.addAll(filter.languages)
        }
        val clause = " WHERE " + where.joinToString(" AND ")
        return BuiltQuery("SELECT * FROM notes$clause ORDER BY created_at DESC", args)
    }

    /** The newest note that is not being recorded, and note [alsoId] when given: what the link to the last note picks from. */
    fun latest(alsoId: String?): BuiltQuery {
        val newest = "SELECT id FROM notes WHERE append_to IS NULL AND status != 'recording' ORDER BY created_at DESC LIMIT 1"
        if (alsoId == null) return BuiltQuery("SELECT * FROM notes WHERE id IN ($newest)", emptyList())
        return BuiltQuery("SELECT * FROM notes WHERE id IN ($newest) OR (id = ? AND append_to IS NULL) ORDER BY created_at DESC", listOf(alsoId))
    }
}
