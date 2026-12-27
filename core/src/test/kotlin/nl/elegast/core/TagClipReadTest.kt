package nl.elegast.core

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechEngine
import nl.elegast.core.internal.TranscriptResult
import nl.elegast.core.internal.readTagClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The spoken tag clip leaves no file and no loaded model behind. */
class TagClipReadTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val released = AtomicInteger()

    private object NoModel : SpeechEngine {
        override fun ready() = false
        override suspend fun transcribe(speech: Speech): TranscriptResult = error("not used")
        override suspend fun transcribe(pcm: File, beforeEachPiece: () -> Unit): TranscriptResult = error("not used")
        override suspend fun release(whileReleased: () -> Unit) = Unit
    }

    @Test
    fun aCancelWhileTheClipStopsStillCleansUp() = runBlocking {
        val clip = tmp.newFile("tag-clip.pcm")
        val stopping = CountDownLatch(1)
        val mayStop = CountDownLatch(1)
        val reading = launch(Dispatchers.Default) {
            readTagClip(clip, NoModel, { stopping.countDown(); mayStop.await(); 0L }, { released.incrementAndGet() })
        }
        stopping.await()
        reading.cancel()
        mayStop.countDown()
        reading.join()

        assertTrue(reading.isCancelled)
        assertFalse(clip.exists())
        assertEquals(1, released.get())
    }

    @Test
    fun aClipThatCannotBeReadCleansUp() = runBlocking {
        val clip = tmp.newFile("tag-clip.pcm")

        val result = readTagClip(clip, NoModel, { 16_000L }, { released.incrementAndGet() })

        assertEquals("The transcription model is not on this phone yet", result.error)
        assertEquals(FailureReason.MODEL_MISSING, result.reason)
        assertFalse(clip.exists())
        assertEquals(1, released.get())
    }
}
