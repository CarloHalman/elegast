package nl.elegast.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import nl.elegast.core.internal.SegmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The raw recording goes once the text is saved and the audio is kept, whichever of the two comes last. */
class RawRecordingTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aNoteReadBeforeItsAudioIsKeptLosesItsRawRecordingOnceEncoded() = runBlocking {
        // Stopped while another note was read, so it was read before it was encoded.
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)
        f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) { PipelineFixture.SPEECH }
        assertTrue(pcm.isFile)

        f.pipeline.encodeAll()

        val note = f.dao.note("n1")
        assertFalse(pcm.exists())
        assertEquals(null, note.pcmPath)
        assertTrue(f.file("n1.ogg").isFile)
        assertEquals(f.file("n1.ogg").path, note.audioPath)
    }

    @Test
    fun aNoteReadWhileItsAudioIsEncodedLosesItsRawRecordingOnlyOnceBothAreSaved() = runBlocking {
        // The queue reads a note and encodes the waiting audio at the same time.
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)
        val textMayCome = CompletableDeferred<Unit>()
        val reading = launch {
            f.pipeline.transcribe(f.dao.note("n1"), keepNoAudio = false) {
                textMayCome.await()
                PipelineFixture.SPEECH
            }
        }
        yield()

        f.pipeline.encodeAll()
        assertTrue("the text is not saved yet", pcm.isFile)
        assertEquals(f.file("n1.ogg").path, f.dao.note("n1").audioPath)

        textMayCome.complete(Unit)
        reading.join()
        assertFalse(pcm.exists())
        assertEquals(null, f.dao.note("n1").pcmPath)
        assertEquals("done", f.status("n1"))
    }

    @Test
    fun aFailedNoteKeepsItsRawRecordingWhenEncoded() = runBlocking {
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.FAILED, pcm = pcm)

        f.pipeline.encodeAll()

        assertTrue(pcm.isFile)
        assertEquals(pcm.path, f.dao.note("n1").pcmPath)
        assertTrue(f.file("n1.ogg").isFile)
    }

    @Test
    fun aRawRecordingLeftByAStoppedProcessGoesAtTheNextStart() = runBlocking {
        // The process was stopped after the text was saved and before the raw recording was deleted.
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.DONE, pcm = pcm, audio = f.opus("n1"))
        f.dao.insertSegments(listOf(SegmentEntity(noteId = "n1", index = 0, startMs = 0, endMs = 1000, speaker = null, paragraphBreak = true, text = "Buy milk")))

        f.pipeline.recover(null)

        assertFalse(pcm.exists())
        assertEquals(null, f.dao.note("n1").pcmPath)
        assertTrue(f.file("n1.ogg").isFile)
    }
}
