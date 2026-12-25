package nl.elegast.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import nl.elegast.core.StartResult
import nl.elegast.core.TagClipResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagClipTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var startResult = StartResult.STARTED
    private val reading = CompletableDeferred<TagClipResult>()
    private var cancels = 0
    private val clip = TagClip(scope, { startResult }, { reading.await() }, { cancels++ })

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theWordsWaitUntilAScreenTakesThem() {
        clip.start()
        assertEquals(Speaking.RECORDING, clip.speaking)
        clip.stop()
        assertEquals(Speaking.READING, clip.speaking)

        // No screen is there while the clip is read, as during a rotation.
        reading.complete(TagClipResult(listOf("work")))

        assertEquals(Speaking.IDLE, clip.speaking)
        assertEquals(listOf("work"), clip.takeResult()?.words)
        assertNull(clip.takeResult())
    }

    @Test
    fun closingWhileRecordingCancelsTheClip() {
        clip.start()
        clip.close()
        assertEquals(1, cancels)
        assertEquals(Speaking.IDLE, clip.speaking)
    }

    @Test
    fun closingWhileReadingDropsTheWords() {
        clip.start()
        clip.stop()
        clip.close()
        reading.complete(TagClipResult(listOf("work")))
        assertEquals(Speaking.IDLE, clip.speaking)
        assertNull(clip.takeResult())
    }

    @Test
    fun closingWhenIdleLeavesAnotherClipAlone() {
        clip.close()
        assertEquals(0, cancels)
    }

    @Test
    fun aRefusedStartStaysIdle() {
        startResult = StartResult.NEEDS_MICROPHONE_PERMISSION
        assertEquals(StartResult.NEEDS_MICROPHONE_PERMISSION, clip.start())
        assertEquals(Speaking.IDLE, clip.speaking)
    }
}
