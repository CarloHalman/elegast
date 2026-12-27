package nl.elegast.core

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.time.LocalDate
import nl.elegast.core.internal.SearchQuery
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Runs the note list query on a real SQLite database with the full text index, built from the newest schema file. */
class SearchSqlTest {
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

    private fun note(id: String, createdAt: Long = 0, offsetSeconds: Int = 0, text: String = "") {
        db.prepareStatement(
            "INSERT INTO notes (id, created_at, utc_offset_seconds, duration_ms, mode, title, status) VALUES (?, ?, ?, 0, 'quick', '', 'done')",
        ).use {
            it.setString(1, id)
            it.setLong(2, createdAt)
            it.setInt(3, offsetSeconds)
            it.executeUpdate()
        }
        db.prepareStatement("INSERT INTO segments (note_id, idx, start_ms, end_ms, paragraph_break, text) VALUES (?, 0, 0, 0, 1, ?)").use {
            it.setString(1, id)
            it.setString(2, text)
            it.executeUpdate()
        }
    }

    private fun search(query: String, filter: NoteFilter = NoteFilter()): List<String> {
        val built = SearchQuery.notes(query, filter)
        return db.prepareStatement(built.sql).use { statement ->
            built.args.forEachIndexed { i, arg -> statement.setObject(i + 1, arg) }
            statement.executeQuery().use { rs ->
                val ids = ArrayList<String>()
                while (rs.next()) ids.add(rs.getString("id"))
                ids
            }
        }
    }

    @Test
    fun aWordTypedWithASeparateAccentMarkIsFound() {
        note("a", text = "een na\u00efef idee")
        note("b", text = "een ander idee")

        assertEquals(listOf("a"), search("na\u00efef"))
        // The same word with the mark as its own character, as some keyboards and pasted text give it.
        assertEquals(listOf("a"), search("nai\u0308ef"))
    }

    @Test
    fun aDayHoldsTheNotesMadeOnItWhereverThePhoneIsNow() {
        val hour = 3_600_000L
        // 25 December 2026 00:00 UTC
        val christmas = 1_798_156_800_000L
        note("just-after-midnight-in-amsterdam", createdAt = christmas - hour / 2, offsetSeconds = 3600)
        note("late-evening-in-london", createdAt = christmas + 23 * hour + hour / 2, offsetSeconds = 0)
        note("next-morning-in-amsterdam", createdAt = christmas + 23 * hour + hour / 2, offsetSeconds = 3600)
        note("evening-before-in-new-york", createdAt = christmas + 2 * hour, offsetSeconds = -5 * 3600)

        val day = LocalDate.of(2026, 12, 25)
        assertEquals(
            setOf("just-after-midnight-in-amsterdam", "late-evening-in-london"),
            search("", NoteFilter(fromDate = day, toDate = day)).toSet(),
        )
        assertEquals(
            setOf("evening-before-in-new-york"),
            search("", NoteFilter(toDate = day.minusDays(1))).toSet(),
        )
        assertEquals(
            setOf("next-morning-in-amsterdam"),
            search("", NoteFilter(fromDate = day.plusDays(1))).toSet(),
        )
    }

    @Test
    fun searchIgnoresCaseAndAccents() {
        note("a", text = "\u00c9\u00e9n keer naar Belgi\u00eb")

        assertEquals(listOf("a"), search("\u00e9\u00e9n belgie"))
        assertEquals(listOf("a"), search("EEN"))
    }

    @Test
    fun searchFindsTheTextOfAHandEditAndNotTheOldOne() {
        note("a", text = "Buy mill today")

        // The queries of NoteDao.setSegmentText and NoteDao.deleteSegment: the index follows through its triggers.
        exec("UPDATE segments SET text = 'Buy milk today' WHERE note_id = 'a' AND idx = 0")
        assertEquals(listOf("a"), search("milk"))
        assertEquals(emptyList<String>(), search("mill"))

        exec("DELETE FROM segments WHERE note_id = 'a' AND idx = 0")
        assertEquals(emptyList<String>(), search("milk"))
    }

    @Test
    fun aRecordingAddedToANoteIsNoNoteOfItsOwnAndItsWordsFindTheNote() {
        note("main", text = "first thought")
        exec("INSERT INTO notes (id, created_at, utc_offset_seconds, duration_ms, mode, title, status, append_to) VALUES ('part', 5, 0, 0, 'quick', '', 'done', 'main')")
        // The words of the part are saved on the note it was added to.
        exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, paragraph_break, text) VALUES ('main', 1, 0, 0, 1, 'later addition')")

        assertEquals(listOf("main"), search(""))
        assertEquals(listOf("main"), search("addition"))
    }

    private fun latest(alsoId: String?): List<String> {
        val built = SearchQuery.latest(alsoId)
        return db.prepareStatement(built.sql).use { statement ->
            built.args.forEachIndexed { i, arg -> statement.setObject(i + 1, arg) }
            statement.executeQuery().use { rs ->
                val ids = ArrayList<String>()
                while (rs.next()) ids.add(rs.getString("id"))
                ids
            }
        }
    }

    @Test
    fun theLinkToTheLastNoteReadsOnlyTheNewestNoteAndTheOneOpened() {
        note("old", createdAt = 1_000)
        note("opened", createdAt = 2_000)
        note("newest", createdAt = 3_000)
        note("part", createdAt = 4_000)
        note("recording", createdAt = 5_000)
        exec("UPDATE notes SET append_to = 'old' WHERE id = 'part'")
        exec("UPDATE notes SET status = 'recording' WHERE id = 'recording'")

        assertEquals(listOf("newest"), latest(null))
        assertEquals(listOf("newest", "opened"), latest("opened"))
        assertEquals(listOf("newest"), latest("newest"))
        assertEquals("a part is no note of its own", listOf("newest"), latest("part"))
        assertEquals(listOf("newest"), latest("gone"))
    }
}
