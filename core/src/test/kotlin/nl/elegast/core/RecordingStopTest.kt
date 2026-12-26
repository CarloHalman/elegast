package nl.elegast.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What is kept when the recorder stops. */
class RecordingStopTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun onlyAnEmptyRecordingIsDropped() = runBlocking {
        val empty = f.pipeline.startNote("empty", PipelineFixture.NOW, 0, NoteMode.QUICK)
        empty.writeBytes(ByteArray(0))
        val short = f.pipeline.startNote("short", PipelineFixture.NOW, 0, NoteMode.QUICK)
        short.writeBytes(ByteArray(3200))

        assertFalse(f.pipeline.finishRecording("empty", null))
        // Kept by what is in the file: the old check used the recorder's counter, which misses a block whose write failed.
        assertTrue(f.pipeline.finishRecording("short", null))

        assertEquals(setOf("short"), f.dao.notes.keys)
        assertEquals("pending", f.status("short"))
        assertEquals(100L, f.dao.note("short").durationMs)
        assertTrue(short.isFile)
    }

    @Test
    fun aShortRecordingThatBrokeOffIsKeptAsFailed() = runBlocking {
        val pcm = f.pipeline.startNote("n1", PipelineFixture.NOW, 0, NoteMode.QUICK)
        pcm.writeBytes(ByteArray(3200))

        f.pipeline.finishRecording("n1", IllegalStateException("The microphone stopped with error -3"))

        assertEquals("failed", f.status("n1"))
        assertTrue(pcm.isFile)
        assertTrue(f.pipeline.retry("n1"))
    }

    @Test
    fun theNoteKeepsTheModeItWasStartedIn() = runBlocking {
        f.pipeline.startNote("m1", PipelineFixture.NOW, 0, NoteMode.MEETING).writeBytes(ByteArray(3200))

        f.pipeline.finishRecording("m1", null)

        assertEquals("meeting", f.dao.note("m1").mode)
    }

    @Test
    fun aNoteKeepsItsOwnMode() = runBlocking {
        f.pipeline.startNote("n1", PipelineFixture.NOW, 0, NoteMode.NOTE).writeBytes(ByteArray(3200))

        f.pipeline.finishRecording("n1", null)

        assertEquals("note", f.dao.note("n1").mode)
    }
}
