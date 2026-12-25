package nl.elegast.core.internal

import nl.elegast.core.NoteFilter

internal data class BuiltQuery(val sql: String, val args: List<Any>)

internal object SearchQuery {
    /**
     * One FTS match term per word the user typed, each matching words that start with it. A word keeps the accent marks
     * written as characters of their own. Characters with a meaning in the FTS syntax are dropped.
     */
    fun matchTerms(query: String): List<String> =
        Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*").findAll(query).map { "\"${it.value}*\"" }.toList()

    /** The SQL for the note list: newest first, narrowed by the words, the date range, the mode, the tags and the language. */
    fun notes(query: String, filter: NoteFilter): BuiltQuery {
        val where = ArrayList<String>()
        val args = ArrayList<Any>()
        // Each word is matched on its own, so the words of one search may sit in different lines of a note.
        for (term in matchTerms(query)) {
            where.add("id IN (SELECT segments.note_id FROM segments JOIN segments_fts ON segments_fts.rowid = segments.id WHERE segments_fts MATCH ?)")
            args.add(term)
        }
        filter.fromMillis?.let {
            where.add("created_at >= ?")
            args.add(it)
        }
        filter.toMillis?.let {
            where.add("created_at <= ?")
            args.add(it)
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
        val clause = if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")
        return BuiltQuery("SELECT * FROM notes$clause ORDER BY created_at DESC", args)
    }
}
