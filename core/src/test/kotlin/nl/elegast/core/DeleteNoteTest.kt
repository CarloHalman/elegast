package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Deleting a note removes its files. A file left behind would come back as a note at the next start. */
class DeleteNoteTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun deleteRemovesEveryFileOfTheNoteAndNothingElse() = runBlocking {
        f.row("n1", NoteStatus.FAILED, pcm = f.pcm("n1"), audio = f.opus("n1"))
        f.file("n1.wav").writeBytes(ByteArray(100))
        f.file("n1.ogg.part").writeBytes(ByteArray(100))
        File(f.cache, "decoded-n1.pcm").writeBytes(ByteArray(100))
        f.row("n2", NoteStatus.DONE, audio = f.opus("n2"))

        File(f.cache, "share").mkdirs()
        File(f.cache, "share/n1.md").writeText("Buy milk")

        f.pipeline.delete(listOf("n1"), activeId = null)

        assertEquals(listOf("n2.ogg"), f.recordings.list()!!.toList())
        assertFalse(File(f.cache, "decoded-n1.pcm").exists())
        assertFalse(File(f.cache, "share").exists())
        assertEquals(setOf("n2"), f.dao.notes.keys)
    }

    @Test
    fun aNoteDeletedWhileItIsReadGetsNoText() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) {
            f.pipeline.delete(listOf("n1"), activeId = null)
            PipelineFixture.SPEECH
        }

        assertEquals(emptySet<String>(), f.dao.notes.keys)
        assertTrue(f.dao.segments.isEmpty())
        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
        assertFalse(f.dao.saveTranscript("n1", "en", "Buy milk", emptyList(), PipelineFixture.NOW))
    }

    @Test
    fun theNoteBeingRecordedIsLeftOut() = runBlocking {
        // Deleting its file mid recording loses what is recorded after it: the recorder writes on into a file that is gone.
        val recording = f.pcm("rec")
        f.row("rec", NoteStatus.RECORDING, pcm = recording)
        f.row("old", NoteStatus.DONE, audio = f.opus("old"))

        f.pipeline.delete(listOf("rec", "old"), activeId = "rec")

        assertTrue(recording.isFile)
        assertEquals(setOf("rec"), f.dao.notes.keys)
        assertFalse(f.file("old.ogg").exists())
    }

    @Test
    fun aKillRightAfterTheRowsWentLeavesNoFileThatComesBack() = runBlocking {
        f.row("n1", NoteStatus.DONE, pcm = f.pcm("n1"), audio = f.opus("n1"))
        var killed: FakeNoteDao? = null
        f.dao.afterDeleteNotes = {
            killed = f.dao.copy()
            throw ProcessKilled()
        }

        // The simulated kill ends the delete halfway, as a real kill would.
        val thrown = runCatching {
            f.pipeline.delete(listOf("n1"), activeId = null)
        }.exceptionOrNull()
        assertTrue("the simulated kill happened", thrown is ProcessKilled)
        val restarted = f.restartWith(killed!!)
        restarted.pipeline.recover(activeId = null)

        assertEquals(emptySet<String>(), restarted.dao.notes.keys)
        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
    }

    @Test
    fun audioAnEncodeNamedWhileTheNoteWasDeletedGoesToo() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        // The encode gave its file the final name after the first pass over the files.
        f.dao.afterDeleteNotes = { f.opus("n1") }

        f.pipeline.delete(listOf("n1"), activeId = null)

        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
    }

    /** Stands for the process being killed: nothing after it runs. */
    private class ProcessKilled : Error()
}
