package nl.elegast.core

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What a new process finds after the old one was killed while recording or transcribing. */
class RecoveryTest {
    @get:Rule
    internal val f = PipelineFixture()

    @Test
    fun aCutOffRecordingIsQueuedWithItsAudio() = runBlocking {
        val pcm = f.pcm("n1", seconds = 3)
        f.row("n1", NoteStatus.RECORDING, pcm = pcm)

        f.pipeline.recover(activeId = null)

        assertEquals("pending", f.status("n1"))
        assertEquals(3000L, f.dao.note("n1").durationMs)
        assertTrue(pcm.isFile)
    }

    @Test
    fun recoveryLeavesTheRecordingThatIsRunningNowAlone() = runBlocking {
        // A widget tap can start a new recording while the engine still recovers from the last process.
        val pcm = f.pipeline.startNote("active", PipelineFixture.NOW, 0, NoteMode.QUICK)
        pcm.writeBytes(ByteArray(32_000))

        f.pipeline.recover(activeId = "active")

        assertEquals("recording", f.status("active"))
        // Queued, it would be encoded and transcribed from half a file, and its raw audio deleted while recording.
        assertEquals(null, f.pipeline.nextPending())
        assertEquals(false, f.pipeline.needsEncoding())
    }

    @Test
    fun anInterruptedTranscriptionRunsAgain() = runBlocking {
        f.row("n1", NoteStatus.TRANSCRIBING, pcm = f.pcm("n1"))

        f.pipeline.recover(activeId = null)

        assertEquals("pending", f.status("n1"))
    }

    @Test
    fun aTranscriptionThatStoppedTheAppTwiceFailsWithItsCodeAndCount() = runBlocking {
        f.row("n1", NoteStatus.TRANSCRIBING, pcm = f.pcm("n1"))
        f.dao.notes["n1"] = f.dao.note("n1").copy(attempts = 2)

        f.pipeline.recover(activeId = null)

        assertEquals("failed", f.status("n1"))
        val error = f.dao.note("n1").error
        assertEquals(FailureReason.TRANSCRIPTION_CRASHED, nl.elegast.core.internal.Failures.reasonOfStored(error))
        assertEquals(2, nl.elegast.core.internal.Failures.countOfStored(error))
    }

    @Test
    fun theStartClearsDecodedAudioAndTheLastSharedFile() = runBlocking {
        File(f.cache, "decoded-n1.pcm").writeBytes(ByteArray(100))
        File(f.cache, "share").mkdirs()
        File(f.cache, "share/notes.zip").writeBytes(ByteArray(100))

        f.pipeline.recover(activeId = null)

        assertEquals(emptyList<String>(), f.cache.list()!!.toList())
    }

    @Test
    fun aRecoveryTriedAgainLeavesTheSharedFileAlone() = runBlocking {
        File(f.cache, "share").mkdirs()
        File(f.cache, "share/notes.zip").writeBytes(ByteArray(100))
        f.pipeline.recover(activeId = null)
        assertEquals(emptyList<String>(), f.cache.list()!!.toList())

        // An export made after the first recovery is still being read by another app when a failed recovery is retried.
        File(f.cache, "share").mkdirs()
        File(f.cache, "share/notes.zip").writeBytes(ByteArray(100))
        File(f.cache, "decoded-n1.pcm").writeBytes(ByteArray(100))
        f.pipeline.recover(activeId = null)

        assertTrue(File(f.cache, "share/notes.zip").isFile)
        assertTrue(File(f.cache, "decoded-n1.pcm").isFile)
        // A new process clears the cache again.
        f.restartWith(f.dao).pipeline.recover(activeId = null)
        assertEquals(emptyList<String>(), f.cache.list()!!.toList())
    }

    @Test
    fun rowsLeftStuckByAFailedWriteGoBackWithoutCountingAnAttempt() = runBlocking {
        // A full storage made the stop and the failed mark fail in this process; the files are fine.
        f.row("stopped", NoteStatus.RECORDING, pcm = f.pcm("stopped", seconds = 2))
        f.row("read", NoteStatus.TRANSCRIBING, pcm = f.pcm("read"))
        f.dao.notes["read"] = f.dao.note("read").copy(attempts = 1)
        f.row("active", NoteStatus.RECORDING, pcm = f.pcm("active"))

        f.pipeline.putBackStuck(activeId = "active")

        assertEquals("pending", f.status("stopped"))
        assertEquals(2000L, f.dao.note("stopped").durationMs)
        assertEquals("pending", f.status("read"))
        assertEquals(0, f.dao.note("read").attempts)
        assertEquals("recording", f.status("active"))
    }
}
