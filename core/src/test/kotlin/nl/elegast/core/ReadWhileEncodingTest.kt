package nl.elegast.core

import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.NoteDao
import nl.elegast.core.internal.NotePipeline
import nl.elegast.core.internal.readWhileEncoding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The queue reads a note while it encodes the waiting audio: a failure of the encoding must not stop the reading. */
class ReadWhileEncodingTest {
    @get:Rule
    internal val f = PipelineFixture()

    /** The database of [f], where saving the path of a kept audio file fails, as on a full storage. */
    private class AudioPathFails(inner: FakeNoteDao, val failed: CompletableDeferred<Unit>) : NoteDao by inner {
        override suspend fun setAudioPath(id: String, audioPath: String?): Int {
            failed.complete(Unit)
            throw IllegalStateException("database or disk is full")
        }
    }

    @Test
    fun aFailedWriteOfTheEncodingLetsTheReadingFinishAndKeepsTheRawRecording() = runBlocking {
        val failed = CompletableDeferred<Unit>()
        val pipeline = NotePipeline(AudioPathFails(f.dao, failed), f.recordings, f.cache, f.codec, { f.now }, { ZoneId.of("UTC") }, { f.free })
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)

        val read = readWhileEncoding({ pipeline.encodeAll() }) {
            val note = pipeline.nextPending()!!
            pipeline.transcribe(note, keepNoAudio = false) {
                // The encoding fails while the note is being read.
                failed.await()
                delay(100)
                PipelineFixture.SPEECH
            }
            true
        }

        assertTrue(read)
        assertEquals("done", f.status("n1"))
        assertEquals(listOf("Buy milk today"), f.dao.getSegments("n1").map { it.text })
        // No kept audio was saved, so the raw recording stays for the next run to encode.
        assertNull(f.dao.note("n1").audioPath)
        assertTrue(pcm.isFile)
    }
}
