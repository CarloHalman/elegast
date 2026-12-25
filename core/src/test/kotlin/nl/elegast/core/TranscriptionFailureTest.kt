package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A failed transcription keeps the note and everything needed to retry it. */
class TranscriptionFailureTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aFailedTranscriptionKeepsTheRawRecording() = runBlocking {
        val pcm = f.pcm("n1")
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm, audio = opus)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { throw IllegalStateException("The model could not be loaded") }

        val note = f.dao.note("n1")
        assertEquals("failed", note.status)
        assertEquals("The model could not be loaded", note.error)
        // Deleting it leaves only the Opus file: when that file is broken, the speech is gone for good.
        assertTrue(pcm.isFile)
        assertEquals(pcm.path, note.pcmPath)
        assertTrue(opus.isFile)
    }

    @Test
    fun aRetryReadsTheRawRecordingAndThenSavesTheText() = runBlocking {
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm, audio = f.opus("n1"))
        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { throw OutOfMemoryError() }
        assertEquals("failed", f.status("n1"))

        assertTrue(f.pipeline.retry("n1"))
        var source: File? = null
        f.pipeline.transcribe(f.pipeline.nextPending()!!, keepNoAudio = false) {
            source = it
            PipelineFixture.SPEECH
        }

        assertEquals(pcm, source)
        assertEquals("done", f.status("n1"))
        assertEquals("Buy milk today", f.dao.getSegments("n1").single().text)
    }

    @Test
    fun outOfMemoryMarksTheNoteFailedAndKeepsIt() = runBlocking {
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = true) { throw OutOfMemoryError("Failed to allocate") }

        assertEquals("failed", f.status("n1"))
        assertTrue(pcm.isFile)
    }

    @Test
    fun aNoteWithoutRawAudioIsReadFromItsKeptAudio() = runBlocking {
        val opus = f.opus("n1")
        f.row("n1", NoteStatus.PENDING, audio = opus)

        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals(listOf(opus), f.codec.decoded)
        assertEquals("done", f.status("n1"))
        assertTrue(opus.isFile)
    }

    @Test
    fun aFailedSaveLeavesNoHalfTranscript() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        // The note is deleted while it is read: the paragraphs no longer have a note to belong to.
        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) {
            f.dao.notes.remove("n1")
            PipelineFixture.SPEECH
        }

        assertEquals(emptyList<Any>(), f.dao.segments)
    }
}
