package nl.elegast.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The kept audio file is only used once it is complete. */
class KeptAudioFileTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aGoodOpusFileBecomesTheAudio() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.ogg").path, f.dao.note("n1").audioPath)
        assertEquals(listOf("n1.ogg", "n1.pcm"), f.recordings.list()!!.sorted())
    }

    @Test
    fun theOpusFileHasNoFinalNameWhileItIsWritten() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        var finalNameSeen = true
        f.codec.opus = { pcm, target ->
            target.writeBytes(FakeCodec.OGG_MARK + pcm.readBytes().copyOf(1000))
            // A kill here must not leave a half file that looks finished.
            finalNameSeen = f.file("n1.ogg").exists()
            target.appendBytes(pcm.readBytes().copyOfRange(1000, 32_000))
        }

        f.pipeline.encode(f.dao.note("n1"))

        assertFalse(finalNameSeen)
        assertEquals(f.file("n1.ogg").path, f.dao.note("n1").audioPath)
    }

    @Test
    fun anOpusFileThatIsNotOggIsNotKept() = runBlocking {
        // The muxer failed to finish the file, and the encoder returned as if all was well.
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.codec.opus = { _, target -> target.writeBytes(ByteArray(0)) }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.wav").path, f.dao.note("n1").audioPath)
        assertFalse(f.file("n1.ogg").exists())
    }

    @Test
    fun anOpusFileShorterThanTheRecordingIsNotKeptAndTheWavIsMadeFromTheRawRecording() = runBlocking {
        // The encoder stopped early and the muxer still wrote a whole file: one second of five.
        val pcm = f.pcm("n1", seconds = 5)
        f.row("n1", NoteStatus.PENDING, pcm = pcm)
        f.codec.opus = { raw, target -> target.writeBytes(FakeCodec.OGG_MARK + raw.readBytes().copyOf(32_000)) }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.wav").path, f.dao.note("n1").audioPath)
        assertEquals(44L + 5 * 32_000, f.file("n1.wav").length())
        assertFalse(f.file("n1.ogg").exists())
        assertTrue(pcm.isFile)
    }

    @Test
    fun anOpusFileThatIsLongerThanTheRecordingIsNotKept() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1", seconds = 5))
        f.codec.opus = { raw, target -> target.writeBytes(FakeCodec.OGG_MARK + raw.readBytes() + ByteArray(5 * 32_000)) }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.wav").path, f.dao.note("n1").audioPath)
    }

    @Test
    fun anOpusFileWithinTheSlackOfTheRecordingIsKept() = runBlocking {
        // The encoder pads the last frame, so a file a little longer or shorter is whole.
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1", seconds = 5))
        f.codec.opus = { raw, target -> target.writeBytes(FakeCodec.OGG_MARK + raw.readBytes().copyOf(5 * 32_000 - 640)) }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.ogg").path, f.dao.note("n1").audioPath)
    }

    @Test
    fun anOpusFileWhoseLengthCannotBeReadIsNotKept() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.codec.opusMillis = { null }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.wav").path, f.dao.note("n1").audioPath)
    }

    @Test
    fun aFailedOpusEncodeFallsBackToWav() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.codec.opus = { _, target ->
            target.writeBytes(FakeCodec.OGG_MARK)
            throw IllegalStateException("No Opus encoder")
        }

        f.pipeline.encode(f.dao.note("n1"))

        assertEquals(f.file("n1.wav").path, f.dao.note("n1").audioPath)
        assertEquals(44L + 32_000, f.file("n1.wav").length())
        assertFalse(f.file("n1.ogg").exists())
    }

    @Test
    fun aShortWavIsNotKeptAndTheRawRecordingSurvivesTheTranscript() = runBlocking {
        val pcm = f.pcm("n1")
        f.row("n1", NoteStatus.PENDING, pcm = pcm)
        f.codec.opus = { _, _ -> throw IllegalStateException("No Opus encoder") }
        f.codec.wav = { _, target -> target.writeBytes(ByteArray(44)) }

        f.pipeline.encode(f.dao.note("n1"))
        f.pipeline.transcribe(f.pipeline.nextPending()!!, keepNoAudio = false) { PipelineFixture.SPEECH }

        assertEquals(null, f.dao.note("n1").audioPath)
        assertFalse(f.file("n1.wav").exists())
        // With a cut off WAV as the audio, the raw recording would be deleted after the transcript.
        assertTrue(pcm.isFile)
        assertEquals("done", f.status("n1"))
    }

    @Test
    fun audioEncodedWhileTheNoteIsDeletedIsRemoved() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        val note = f.dao.note("n1")
        val encode = f.codec.opus
        f.codec.opus = { pcm, target ->
            encode(pcm, target)
            runBlocking { f.pipeline.delete(listOf("n1"), activeId = null) }
        }

        f.pipeline.encode(note)

        assertEquals(emptyList<String>(), f.recordings.list()!!.toList())
    }
}
