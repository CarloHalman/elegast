package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        f.pipeline.delete(listOf("n1"))

        assertEquals(listOf("n2.ogg"), f.recordings.list()!!.toList())
        assertFalse(File(f.cache, "decoded-n1.pcm").exists())
        assertFalse(File(f.cache, "share").exists())
        assertEquals(setOf("n2"), f.dao.notes.keys)
    }
}
