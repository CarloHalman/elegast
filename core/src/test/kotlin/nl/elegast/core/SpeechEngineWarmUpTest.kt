package nl.elegast.core

import android.content.ContextWrapper
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.elegast.core.internal.EngineKind
import nl.elegast.core.internal.ModelManager
import nl.elegast.core.internal.ModelSpec
import nl.elegast.core.internal.Recognizer
import nl.elegast.core.internal.SherpaEngine
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.TranscriptResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The model load at record start must not swap the model under a note the queue is reading. */
class SpeechEngineWarmUpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun stop() = scope.cancel()

    /** A model that must be told its language, so each language is a load of its own. */
    private val spec = ModelSpec("model-c", "Model c", listOf("nl", "de"), "https://example.invalid/c.tar.bz2", 1, null, setOf("c.bin"), EngineKind.COHERE_TRANSCRIBE)

    /** Cuts a note into two pieces, and waits between them until [goOn] opens. */
    private class TwoPieces : SpeechCutter {
        val between = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        private var flushed = false
        private var given = 0

        override fun accept(window: FloatArray) = Unit

        override fun next(): Speech? {
            if (!flushed || given == 2) return null
            if (given == 1) {
                between.countDown()
                goOn.await(10, TimeUnit.SECONDS)
            }
            given++
            return Speech(0, FloatArray(SpeechCutter.WINDOW))
        }

        override fun flush() {
            flushed = true
        }

        override fun close() = Unit
    }

    private object Silent : Recognizer {
        override fun read(speech: Speech) = TranscriptResult(emptyList(), null)

        override fun release() = Unit
    }

    @Test
    fun aWarmUpWhileANoteIsReadLeavesTheNotesModelLoaded() = runBlocking {
        val dir = File(tmp.root, "no-backup")
        File(dir, "models/model-c").mkdirs()
        File(dir, "models/model-c/c.bin").writeText("weights")
        val context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = dir
        }
        val loads = Collections.synchronizedList(ArrayList<String>())
        var language = "nl"
        val cutter = TwoPieces()
        val engine = SherpaEngine(
            context,
            ModelManager(context, scope, spec.id, listOf(spec)),
            language = { language },
            loader = { _, _, told, _ -> loads += told; Silent },
            newCutter = { cutter },
        )
        val pcm = File(tmp.root, "n1.pcm").also { it.writeBytes(ByteArray(SpeechCutter.WINDOW * 2)) }

        val reading = scope.async { engine.transcribe(pcm) }
        assertTrue(cutter.between.await(10, TimeUnit.SECONDS))
        // A recording in another language starts between two pieces of the note.
        language = "de"
        engine.warmUp { true }
        cutter.goOn.countDown()
        reading.await()
        assertEquals(listOf("nl"), loads)

        // With no note being read, the warm up loads the model of the new recording.
        engine.warmUp { true }
        assertEquals(listOf("nl", "de"), loads)
    }
}
