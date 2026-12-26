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
    fun aMeetingWhoseRowWasLostIsAMeetingAgain() = runBlocking {
        f.pipeline.startNote("m1", PipelineFixture.NOW, 0, NoteMode.MEETING).writeBytes(ByteArray(64_000))
        f.pipeline.startNote("n1", PipelineFixture.NOW, 0, NoteMode.NOTE).writeBytes(ByteArray(64_000))
        f.pipeline.startNote("q1", PipelineFixture.NOW, 0, NoteMode.QUICK).writeBytes(ByteArray(64_000))

        // A new process whose database lost the last writes, rows included.
        val after = f.restartWith(FakeNoteDao())
        after.pipeline.recover(activeId = null)

        assertEquals("meeting", after.dao.note("m1").mode)
        assertEquals("note", after.dao.note("n1").mode)
        assertEquals("quick", after.dao.note("q1").mode)
        assertFalse(f.file("q1.mode").exists())
    }

    @Test
    fun aMeetingKeptAsAudioOnlyIsAMeetingAgain() = runBlocking {
        f.file("m1.mode").writeText("meeting")
        f.opus("m1")

        f.pipeline.recover(activeId = null)

        assertEquals("meeting", f.dao.note("m1").mode)
    }

    @Test
    fun aModeFileThatSaysNothingUsefulIsAQuickNote() = runBlocking {
        f.file("a.mode").writeText("something else")
        f.pcm("a")
        f.file("b.mode").writeBytes(ByteArray(0))
        f.pcm("b")

        f.pipeline.recover(activeId = null)

        assertEquals("quick", f.dao.note("a").mode)
        assertEquals("quick", f.dao.note("b").mode)
    }

    @Test
    fun aModeFileWithNoNoteAndNoAudioIsRemoved() = runBlocking {
        f.file("gone.mode").writeText("meeting")
        f.row("kept", NoteStatus.DONE)
        f.file("kept.mode").writeText("note")
        f.pipeline.startNote("active", PipelineFixture.NOW, 0, NoteMode.MEETING)

        f.pipeline.recover(activeId = "active")

        assertFalse(f.file("gone.mode").exists())
        assertTrue(f.file("kept.mode").exists())
        assertTrue(f.file("active.mode").exists())
    }

    @Test
    fun theModeFileGoesWithTheNoteAndWithAnEmptyRecording() = runBlocking {
        f.pipeline.startNote("m1", PipelineFixture.NOW, 0, NoteMode.MEETING).writeBytes(ByteArray(64_000))
        f.pipeline.startNote("empty", PipelineFixture.NOW, 0, NoteMode.NOTE)
        assertTrue(f.file("m1.mode").exists())

        f.pipeline.finishRecording("empty", null)
        f.pipeline.finishRecording("m1", null)
        f.pipeline.delete(listOf("m1"), activeId = null)

        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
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
