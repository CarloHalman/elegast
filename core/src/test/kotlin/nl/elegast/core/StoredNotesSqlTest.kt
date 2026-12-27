package nl.elegast.core

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import nl.elegast.core.internal.STORED_NOTES
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Runs the query of the note limits on a real SQLite database built from the newest schema file. */
class StoredNotesSqlTest {
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    init {
        val schema = File("schemas/nl.elegast.core.internal.ElegastDb/6.json").readText()
        val pattern = Regex("\"tableName\":\\s*\"([^\"]+)\"|\"createSql\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"|\"(CREATE TRIGGER [^\"]*)\"")
        var table = ""
        for (match in pattern.findAll(schema)) {
            val (name, create, trigger) = match.destructured
            when {
                name.isNotEmpty() -> table = name
                create.isNotEmpty() -> exec(create.replace("\\\"", "\"").replace("\\\\", "\\").replace("\${TABLE_NAME}", table))
                else -> exec(trigger)
            }
        }
    }

    @After
    fun close() = db.close()

    private fun exec(sql: String) = db.createStatement().use { it.execute(sql) }

    private fun note(id: String, createdAt: Long, durationMs: Long, status: String = "done", title: String = "", appendTo: String? = null) {
        db.prepareStatement(
            "INSERT INTO notes (id, created_at, utc_offset_seconds, duration_ms, mode, title, status, append_to) VALUES (?, ?, 0, ?, 'quick', ?, ?, ?)",
        ).use {
            it.setString(1, id)
            it.setLong(2, createdAt)
            it.setLong(3, durationMs)
            it.setString(4, title)
            it.setString(5, status)
            it.setString(6, appendTo)
            it.executeUpdate()
        }
    }

    private fun paragraph(noteId: String, idx: Int, text: String, speaker: String? = null) {
        db.prepareStatement("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES (?, ?, 0, 0, ?, 1, ?)").use {
            it.setString(1, noteId)
            it.setInt(2, idx)
            it.setString(3, speaker)
            it.setString(4, text)
            it.executeUpdate()
        }
    }

    private fun tag(noteId: String, tagId: String) {
        exec("INSERT OR IGNORE INTO tags (id, label, about) VALUES ('$tagId', '$tagId', '')")
        exec("INSERT INTO note_tags (note_id, tag_id) VALUES ('$noteId', '$tagId')")
    }

    private fun rows(): List<List<Any>> = db.prepareStatement(STORED_NOTES).use { statement ->
        statement.executeQuery().use { rs ->
            val out = ArrayList<List<Any>>()
            while (rs.next()) {
                out += listOf(
                    rs.getString("id"), rs.getLong("created_at"), rs.getString("status"), rs.getLong("last_end"), rs.getInt("open_parts"),
                    rs.getInt("row_count"), rs.getLong("text_bytes"), rs.getInt("paragraphs"), rs.getInt("tags"),
                )
            }
            out
        }
    }

    @Test
    fun eachNoteOfItsOwnComesInRecordingOrderWithItsPartsAndSizes() {
        // Recorded later but with an earlier clock: recording order is the order of the rows.
        note("b", createdAt = 5_000, durationMs = 1_000, title = "café")
        paragraph("b", 0, "café", speaker = "Speaker 1")
        paragraph("b", 1, "ok")
        tag("b", "t1")
        tag("b", "t2")
        note("a", createdAt = 1_000, durationMs = 500, status = "pending")
        note("p1", createdAt = 9_000, durationMs = 2_000, appendTo = "b")
        note("p2", createdAt = 7_000, durationMs = 500, status = "failed", appendTo = "b")

        assertEquals(
            listOf(
                // title 5 + "café" 5 + "Speaker 1" 9 + "ok" 2 bytes; the newest part ended at 11 000.
                listOf("b", 5_000L, "done", 11_000L, 1, 3, 21L, 2, 2),
                listOf("a", 1_000L, "pending", 1_500L, 0, 1, 0L, 0, 0),
            ),
            rows(),
        )
    }
}
