package nl.elegast.core

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import nl.elegast.core.internal.ElegastDb_AutoMigration_1_2_Impl
import nl.elegast.core.internal.ElegastDb_AutoMigration_2_3_Impl
import nl.elegast.core.internal.ElegastDb_AutoMigration_3_4_Impl
import nl.elegast.core.internal.ElegastDb_AutoMigration_4_5_Impl
import nl.elegast.core.internal.ElegastDb_AutoMigration_5_6_Impl
import nl.elegast.core.internal.ElegastDb_AutoMigration_6_7_Impl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Runs the migrations on a real SQLite database (the JDBC driver) built from the exported schema files, and compares
 * the result with a database built straight from the newer schema. It also checks what a delete in the newest schema
 * takes along.
 */
class MigrationTest {
    private val schemaDir = File("schemas/nl.elegast.core.internal.ElegastDb")

    /** The create statements of a schema file, each index after its table. The full text search table is left out. */
    private fun createStatements(version: Int): List<String> {
        val text = File(schemaDir, "$version.json").readText()
        val pattern = Regex("\"tableName\":\\s*\"([^\"]+)\"|\"createSql\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        var table = ""
        val statements = ArrayList<String>()
        for (match in pattern.findAll(text)) {
            val name = match.groupValues[1]
            if (name.isNotEmpty()) {
                table = name
            } else {
                statements.add(match.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\").replace("\${TABLE_NAME}", table))
            }
        }
        return statements.filterNot { it.startsWith("CREATE VIRTUAL TABLE") }
    }

    private fun open(): Connection = DriverManager.getConnection("jdbc:sqlite::memory:").also {
        it.createStatement().use { s -> s.execute("PRAGMA foreign_keys = ON") }
    }

    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql) }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rs ->
            val out = ArrayList<List<Any?>>()
            while (rs.next()) out.add((1..rs.metaData.columnCount).map { rs.getObject(it)?.toString() })
            out
        }
    }

    /** Only what the generated migration uses: prepare a statement and step it once. */
    private fun Connection.asRoomConnection(): SQLiteConnection {
        val jdbc = this
        val loader = SQLiteConnection::class.java.classLoader
        return Proxy.newProxyInstance(loader, arrayOf(SQLiteConnection::class.java)) { _, method, args ->
            when (method.name) {
                "prepare" -> {
                    val sql = args[0] as String
                    Proxy.newProxyInstance(loader, arrayOf(SQLiteStatement::class.java)) { _, call, _ ->
                        when (call.name) {
                            "step" -> {
                                jdbc.exec(sql)
                                false
                            }
                            "close" -> null
                            else -> throw UnsupportedOperationException(call.name)
                        }
                    }
                }
                "close" -> null
                else -> throw UnsupportedOperationException(method.name)
            }
        } as SQLiteConnection
    }

    private fun Connection.tableNames() =
        rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").map { it[0] as String }

    private fun Connection.describe(table: String) = listOf(
        rows("PRAGMA table_info(`$table`)").map { it.drop(1) }.sortedBy { it[0].toString() },
        rows("PRAGMA foreign_key_list(`$table`)").map { it.drop(1) }.sortedBy { it.toString() },
        rows("SELECT name, sql FROM sqlite_master WHERE type = 'index' AND tbl_name = '$table' AND sql IS NOT NULL ORDER BY name"),
    )

    @Test
    fun everySchemaVersionHasAMigrationToTheNext() {
        val versions = schemaDir.list()!!.map { it.removeSuffix(".json").toInt() }.sorted()
        assertEquals((1..versions.last()).toList(), versions)
        for (from in 1 until versions.last()) {
            // Throws when a version has no migration, which would leave Room no way but to fail or wipe the notes.
            Class.forName("nl.elegast.core.internal.ElegastDb_AutoMigration_${from}_${from + 1}_Impl")
        }
    }

    @Test
    fun theDatabaseIsNeverWipedOnAMissingMigration() {
        val sources = File("src/main").walk().filter { it.isFile && it.extension == "kt" }.toList()
        assertFalse(sources.isEmpty())
        for (file in sources) assertFalse(file.path, file.readText().contains("fallbackToDestructiveMigration"))
    }

    @Test
    fun theSchemaFilesHoldTheTables() {
        assertEquals(2, createStatements(7).count { it.startsWith("CREATE TABLE") })
        assertEquals(5, createStatements(6).count { it.startsWith("CREATE TABLE") })
        assertEquals(5, createStatements(5).count { it.startsWith("CREATE TABLE") })
        assertEquals(5, createStatements(4).count { it.startsWith("CREATE TABLE") })
        assertEquals(5, createStatements(3).count { it.startsWith("CREATE TABLE") })
        assertEquals(6, createStatements(2).count { it.startsWith("CREATE TABLE") })
        assertEquals(2, createStatements(1).count { it.startsWith("CREATE TABLE") })
    }

    @Test
    fun migratingVersionOneGivesTheVersionTwoSchemaAndKeepsTheNotes() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(1).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL)")
            migrated.exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES ('n1', 0, 0, 10, NULL, 0, 'Hello')")

            ElegastDb_AutoMigration_1_2_Impl().migrate(migrated.asRoomConnection())

            createStatements(2).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            assertEquals(listOf(listOf<Any?>("n1", "0")), migrated.rows("SELECT id, audio_removed FROM notes"))
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', '')")
            migrated.exec("INSERT INTO tag_aliases VALUES ('work', 'Work', 't1')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")
            migrated.exec("DELETE FROM notes WHERE id = 'n1'")
            assertEquals(0, migrated.rows("SELECT * FROM note_tags").size)
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    @Test
    fun migratingVersionTwoDropsTheTagLinksAndKeepsTheTags() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(2).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL, 0)")
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', 'paid things')")
            migrated.exec("INSERT INTO tags VALUES ('t2', 'Home', '')")
            migrated.exec("INSERT INTO tag_aliases VALUES ('work', 'Work', 't1')")
            migrated.exec("INSERT INTO tag_aliases VALUES ('home', 'Home', 't2')")
            migrated.exec("INSERT INTO tag_links VALUES ('t1', 't2')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")

            ElegastDb_AutoMigration_2_3_Impl().migrate(migrated.asRoomConnection())

            createStatements(3).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            assertEquals(listOf(listOf<Any?>("Home", ""), listOf<Any?>("Work", "paid things")), migrated.rows("SELECT label, about FROM tags ORDER BY label"))
            assertEquals(2, migrated.rows("SELECT * FROM tag_aliases").size)
            assertEquals(listOf(listOf<Any?>("n1", "t1")), migrated.rows("SELECT * FROM note_tags"))
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    @Test
    fun migratingVersionThreeAddsTheAttemptCounterAndKeepsTheNotes() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(3).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL, 0)")
            migrated.exec("INSERT INTO notes VALUES ('n2', 2, 0, 3000, 'quick', NULL, '', NULL, '/n2.pcm', 'transcribing', NULL, 0)")
            migrated.exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES ('n1', 0, 0, 10, NULL, 0, 'Hello')")
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', '')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")

            ElegastDb_AutoMigration_3_4_Impl().migrate(migrated.asRoomConnection())

            createStatements(4).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            assertEquals(
                listOf(listOf<Any?>("n1", "done", "/a.ogg", "0"), listOf<Any?>("n2", "transcribing", null, "0")),
                migrated.rows("SELECT id, status, audio_path, attempts FROM notes ORDER BY id"),
            )
            assertEquals(1, migrated.rows("SELECT * FROM segments").size)
            assertEquals(1, migrated.rows("SELECT * FROM note_tags").size)
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    @Test
    fun migratingVersionFourAddsTheEditMarkAndKeepsTheNotes() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(4).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL, 0, 0)")
            migrated.exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES ('n1', 0, 0, 10, NULL, 1, 'Hello')")
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', '')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")

            ElegastDb_AutoMigration_4_5_Impl().migrate(migrated.asRoomConnection())

            createStatements(5).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            // An old note was never edited by hand.
            assertEquals(listOf(listOf<Any?>("n1", "0")), migrated.rows("SELECT id, text_edited FROM notes"))
            assertEquals(1, migrated.rows("SELECT * FROM segments").size)
            assertEquals(1, migrated.rows("SELECT * FROM note_tags").size)
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    @Test
    fun migratingVersionFiveAddsTheNoteLinkOfAddedRecordingsAndKeepsTheNotes() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(5).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL, 0, 0, 1)")
            migrated.exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES ('n1', 0, 0, 10, NULL, 1, 'Hello')")
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', '')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")

            ElegastDb_AutoMigration_5_6_Impl().migrate(migrated.asRoomConnection())

            createStatements(6).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            // An old note is a note of its own, and keeps its hand edit.
            assertEquals(listOf(listOf<Any?>("n1", null, "1")), migrated.rows("SELECT id, append_to, text_edited FROM notes"))
            assertEquals(1, migrated.rows("SELECT * FROM segments").size)
            assertEquals(1, migrated.rows("SELECT * FROM note_tags").size)
        } finally {
            migrated.close()
            fresh.close()
        }
    }

    @Test
    fun migratingVersionSixDropsTheTagsAndKeepsTheNotes() {
        val migrated = open()
        val fresh = open()
        try {
            createStatements(6).forEach { migrated.exec(it) }
            migrated.exec("INSERT INTO notes VALUES ('n1', 1, 0, 5000, 'quick', 'en', 'Hello', '/a.ogg', NULL, 'done', NULL, 0, 0, 1, NULL)")
            migrated.exec("INSERT INTO notes VALUES ('n2', 2, 0, 5000, 'meeting', 'en', 'Hi', NULL, '/n2.pcm', 'pending', NULL, 0, 0, 0, NULL)")
            migrated.exec("INSERT INTO notes VALUES ('p1', 3, 0, 1000, 'quick', NULL, '', '/p1.ogg', NULL, 'done', NULL, 0, 0, 0, 'n1')")
            migrated.exec("INSERT INTO segments (note_id, idx, start_ms, end_ms, speaker, paragraph_break, text) VALUES ('n1', 0, 0, 10, NULL, 1, 'Hello')")
            migrated.exec("INSERT INTO tags VALUES ('t1', 'Work', '')")
            migrated.exec("INSERT INTO tag_aliases VALUES ('work', 'Work', 't1')")
            migrated.exec("INSERT INTO note_tags VALUES ('n1', 't1')")

            ElegastDb_AutoMigration_6_7_Impl().migrate(migrated.asRoomConnection())

            createStatements(7).forEach { fresh.exec(it) }
            assertEquals(fresh.tableNames(), migrated.tableNames())
            for (table in fresh.tableNames()) assertEquals(table, fresh.describe(table), migrated.describe(table))

            // Every note, its text and its audio stay; a quick note becomes a note.
            assertEquals(
                listOf(
                    listOf<Any?>("n1", "note", "/a.ogg", null, "1", null),
                    listOf<Any?>("n2", "meeting", null, "/n2.pcm", "0", null),
                    listOf<Any?>("p1", "note", "/p1.ogg", null, "0", "n1"),
                ),
                migrated.rows("SELECT id, mode, audio_path, pcm_path, text_edited, append_to FROM notes ORDER BY id"),
            )
            assertEquals(listOf(listOf<Any?>("n1", "Hello")), migrated.rows("SELECT note_id, text FROM segments"))
        } finally {
            migrated.close()
            fresh.close()
        }
    }
}
