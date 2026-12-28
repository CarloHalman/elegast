package nl.elegast.core

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.elegast.core.internal.LiveTranscript
import nl.elegast.core.internal.QueueRunner
import nl.elegast.core.internal.RecordLock
import nl.elegast.core.internal.SettingsStore
import nl.elegast.core.internal.SherpaDiarizer
import nl.elegast.core.internal.SpeakerModels
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechEngine
import nl.elegast.core.internal.TranscriptResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** When the queue runs, pauses and goes on, and that a recording never waits for it. */
class QueueRunnerTest {
    @get:Rule
    internal val f = PipelineFixture()

    /** Unconfined: a launched run goes on until it has to wait, before the launch returns. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val recordLock = RecordLock()

    /** Whether Android lets the app go to the foreground for the reading. */
    private var foregroundAllowed = true

    /** Reads a note only once [goOn] is complete. */
    private class GatedSpeech : SpeechEngine {
        val reading = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()

        override fun ready() = true

        override suspend fun transcribe(speech: Speech): TranscriptResult = throw UnsupportedOperationException()

        override suspend fun transcribe(pcm: File, beforeEachPiece: () -> Unit): TranscriptResult {
            reading.complete(Unit)
            goOn.await()
            return PipelineFixture.SPEECH
        }

        override suspend fun release(whileReleased: () -> Unit) = whileReleased()
    }

    private val speech = GatedSpeech()
    private val queue by lazy {
        val speakerModels = SpeakerModels(File(f.root, "speaker-models"), scope)
        QueueRunner(
            { foregroundAllowed }, recordLock, scope, f.pipeline, speech, SettingsStore(ModelRegistryTest.Prefs()),
            LiveTranscript(scope, { throw UnsupportedOperationException() }, { null }), speakerModels, SherpaDiarizer(speakerModels),
        )
    }

    @After
    fun stop() = scope.cancel()

    private suspend fun finishAllRuns() {
        speech.goOn.complete(Unit)
        withTimeout(WAIT_MS) { scope.coroutineContext.job.children.toList().joinAll() }
    }

    @Test
    fun aRecordingAfterAColdStartDoesNotWaitForTheNotesToBeRead() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))

        // Both runs are asked for before the first one could recover, and the recording comes after them.
        recordLock.mutex.lock()
        queue.kick()
        queue.kick()
        val recording = scope.launch { recordLock.holding { } }
        recordLock.mutex.unlock()
        withTimeout(WAIT_MS) { speech.reading.await() }

        withTimeout(WAIT_MS) { recording.join() }

        finishAllRuns()
        assertEquals("done", f.status("n1"))
    }

    @Test
    fun aRecordingAfterAFailedStopDoesNotWaitForTheNotesToBeRead() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        f.row("n2", NoteStatus.RECORDING, pcm = f.pcm("n2"))
        recordLock.activeId = "n2"
        queue.kick()
        withTimeout(WAIT_MS) { speech.reading.await() }

        // The stop of n2 could not save it, so the next run puts its row back.
        recordLock.holding { recordLock.activeId = null }
        queue.kickAfterFailedStop()

        withTimeout(WAIT_MS) { recordLock.holding { } }

        finishAllRuns()
        assertEquals("done", f.status("n1"))
        assertEquals("done", f.status("n2"))
    }

    @Test
    fun aPausedQueueGoesOnWhenAScreenBecomesVisible() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))
        foregroundAllowed = false
        queue.kick()
        finishAllRuns()
        assertTrue(queue.paused.value)

        // Still refused: it pauses again.
        queue.goOnIfPaused()
        finishAllRuns()
        assertTrue(queue.paused.value)
        assertEquals("pending", f.status("n1"))

        foregroundAllowed = true
        queue.goOnIfPaused()
        finishAllRuns()
        assertFalse(queue.paused.value)
        assertEquals("done", f.status("n1"))
    }

    @Test
    fun aQueueThatIsNotPausedGetsNoExtraRun() = runBlocking {
        f.row("n1", NoteStatus.PENDING, pcm = f.pcm("n1"))

        queue.goOnIfPaused()

        finishAllRuns()
        assertEquals("pending", f.status("n1"))
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
