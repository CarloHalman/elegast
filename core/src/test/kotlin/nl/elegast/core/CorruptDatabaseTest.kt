package nl.elegast.core

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File
import java.lang.reflect.Proxy
import nl.elegast.core.internal.CorruptDatabase
import nl.elegast.core.internal.SetAsideOnCorruption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A damaged database is moved aside with all its text, never deleted. */
class CorruptDatabaseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun database(content: String = "damaged"): File {
        val db = File(tmp.root, "elegast.db").apply { writeText(content) }
        File(tmp.root, "elegast.db-wal").writeText("$content wal")
        File(tmp.root, "elegast.db-shm").writeText("$content shm")
        return db
    }

    private fun names() = tmp.root.list()!!.sorted()

    @Test
    fun theFileAndItsSideFilesAreMovedAsideWithTheirContent() {
        val db = database()

        CorruptDatabase.setAside(db.path, now = 1_000)

        assertFalse(db.exists())
        assertEquals(listOf("elegast.db.corrupt-1000", "elegast.db.corrupt-1000-shm", "elegast.db.corrupt-1000-wal"), names())
        assertEquals("damaged", File(tmp.root, "elegast.db.corrupt-1000").readText())
        assertEquals("damaged wal", File(tmp.root, "elegast.db.corrupt-1000-wal").readText())
    }

    @Test
    fun onlyTheNewestSetsStayAside() {
        for (stamp in 1L..5L) {
            database("damage $stamp")
            CorruptDatabase.setAside(File(tmp.root, "elegast.db").path, now = stamp * 1_000)
        }

        val kept = names().filter { !it.contains("-wal") && !it.contains("-shm") }
        assertEquals(listOf("elegast.db.corrupt-3000", "elegast.db.corrupt-4000", "elegast.db.corrupt-5000"), kept)
        assertEquals(CorruptDatabase.KEPT * 3, names().size)
        assertEquals("damage 5", File(tmp.root, "elegast.db.corrupt-5000").readText())
    }

    @Test
    fun theCallbackMovesTheDamagedFileAsideAndStillPassesTheRestOn() {
        val db = database()
        val seen = ArrayList<String>()
        val room = object : SupportSQLiteOpenHelper.Callback(7) {
            override fun onCreate(db: SupportSQLiteDatabase) { seen += "create" }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) { seen += "upgrade $oldVersion $newVersion" }
            override fun onOpen(db: SupportSQLiteDatabase) { seen += "open" }
            // The default would delete the file.
            override fun onCorruption(db: SupportSQLiteDatabase) { seen += "inner corruption" }
        }
        var closed = false
        val handle = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, _ ->
            when (method.name) {
                "getPath" -> db.path
                "close" -> { closed = true; null }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as SupportSQLiteDatabase
        val callback = SetAsideOnCorruption(room) { 42 }

        callback.onCreate(handle)
        callback.onUpgrade(handle, 3, 7)
        callback.onOpen(handle)
        callback.onCorruption(handle)

        assertEquals(7, callback.version)
        assertEquals(listOf("create", "upgrade 3 7", "open"), seen)
        assertTrue(closed)
        assertFalse(db.exists())
        assertEquals("damaged", File(tmp.root, "elegast.db.corrupt-42").readText())
    }
}
