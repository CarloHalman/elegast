package nl.elegast.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A selection of more than 999 notes, more values than SQLite on Android 10 and 11 takes in one query. */
class ManyNotesTest {
    @get:Rule
    internal val f = PipelineFixture()

    private val count = 1200

    private fun manyNotes(): List<String> = (0 until count).map { i ->
        f.row("n$i", NoteStatus.DONE, audio = f.opus("n$i"), createdAt = PipelineFixture.NOW - 60_000 - i)
        f.row("p$i", NoteStatus.DONE, audio = f.opus("p$i"))
        runBlocking { f.dao.setAppendTo("p$i", "n$i") }
        "n$i"
    }

    @Test
    fun deleteTakesEverySelectedNoteWithItsParts() = runBlocking {
        val ids = manyNotes()
        f.row("kept", NoteStatus.DONE, audio = f.opus("kept"))

        f.pipeline.delete(ids, activeId = null)

        assertEquals(setOf("kept"), f.dao.notes.keys)
        assertEquals(listOf("kept.ogg"), f.recordings.list()!!.toList())
    }

    @Test
    fun theNotesOfAnExportAreAllFoundNewestFirst() = runBlocking {
        val ids = manyNotes()

        assertEquals(ids, f.dao.getNotes(ids.reversed()).map { it.id })
    }
}
