package nl.elegast.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A power loss can undo the last database writes while the audio files are already on disk. */
class OrphanRecoveryTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aRecordingWhoseRowWasLostBecomesANoteAgain() = runBlocking {
        val pcm = f.pcm("lost", seconds = 2)
        pcm.setLastModified(PipelineFixture.NOW - 10_000)

        f.pipeline.recover(activeId = null)

        val note = f.dao.note("lost")
        assertEquals("pending", note.status)
        assertEquals(pcm.path, note.pcmPath)
        assertEquals(2000L, note.durationMs)
        assertEquals(PipelineFixture.NOW - 12_000, note.createdAt)
    }

    @Test
    fun keptAudioWhoseRowWasLostBecomesANoteAgain() = runBlocking {
        val opus = f.opus("lost")

        f.pipeline.recover(activeId = null)

        assertEquals("pending", f.status("lost"))
        assertEquals(opus.path, f.dao.note("lost").audioPath)
    }

    @Test
    fun keptAudioWhoseRowWasLostGetsItsLengthOnceItIsRead() = runBlocking {
        f.opus("lost", seconds = 3)
        f.pipeline.recover(activeId = null)

        f.pipeline.transcribe(f.dao.note("lost"), keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals("done", f.status("lost"))
        assertEquals(3000L, f.dao.note("lost").durationMs)
    }

    @Test
    fun aRecordingRowThatLostItsRawAudioUsesTheKeptAudio() = runBlocking {
        // The row went back to recording, but the audio was already encoded and the raw file deleted.
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.RECORDING, pcm = f.file("n1.pcm"))

        f.pipeline.recover(activeId = null)

        assertEquals("pending", f.status("n1"))
        assertEquals(opus.path, f.dao.note("n1").audioPath)
    }

    @Test
    fun aKeptAudioFileTheRowLostIsLinkedAgain() = runBlocking {
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.PENDING)

        f.pipeline.recover(activeId = null)

        assertEquals(opus.path, f.dao.note("n1").audioPath)
    }

    @Test
    fun emptyAndUnfinishedFilesAreCleanedUp() = runBlocking {
        f.file("empty.pcm").writeBytes(ByteArray(0))
        f.file("half.ogg.part").writeBytes(ByteArray(100))

        f.pipeline.recover(activeId = null)

        assertFalse(f.file("empty.pcm").exists())
        assertFalse(f.file("half.ogg.part").exists())
        assertEquals(emptySet<String>(), f.dao.notes.keys)
    }

    @Test
    fun theRunningRecordingIsNoOrphan() = runBlocking {
        val pcm = f.pipeline.startNote("active", PipelineFixture.NOW, 0, NoteMode.QUICK)
        pcm.writeBytes(ByteArray(32_000))

        f.pipeline.recover(activeId = "active")

        assertEquals(1, f.dao.notes.size)
        assertTrue(pcm.isFile)
    }
}
