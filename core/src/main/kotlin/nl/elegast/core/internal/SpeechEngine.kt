package nl.elegast.core.internal

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.ModelState

internal data class TranscriptResult(val words: List<Word>, val language: String?)

/**
 * A transcription engine. The queue, the live transcript and the spoken tags all read through the one engine, so only
 * one model is ever loaded.
 */
internal interface SpeechEngine {
    /** True when it can read now, for example once its model is on the phone. */
    fun ready(): Boolean

    /** Reads one piece of speech into timed words, holding the engine for that piece only. */
    suspend fun transcribe(speech: Speech): TranscriptResult

    /**
     * Reads a recorded 16 kHz mono PCM file. [beforeEachPiece] runs before each piece of speech and can stop the reading
     * by throwing [TranscriptionStopped].
     */
    suspend fun transcribe(pcm: File, beforeEachPiece: () -> Unit = {}): TranscriptResult

    /**
     * Lets go of the loaded model. The next reading loads it again. [whileReleased] runs after that with the model lock
     * still held, so no reading loads the model while it runs.
     */
    suspend fun release(whileReleased: () -> Unit = {})
}

/** The files of the unpacked model that the recogniser needs. The weights file must sit next to the encoder. */
internal class ModelFiles(val dir: File) {
    val encoder = File(dir, "encoder.int8.onnx")
    val encoderWeights = File(dir, "encoder.int8.weights")
    val decoder = File(dir, "decoder.int8.onnx")
    val joiner = File(dir, "joiner.int8.onnx")
    val tokens = File(dir, "tokens.txt")

    val all get() = listOf(encoder, encoderWeights, decoder, joiner, tokens)

    fun isComplete() = all.all { it.isFile && it.length() > 0 }

    fun sizeBytes() = all.sumOf { if (it.isFile) it.length() else 0L }

    companion object {
        /** The names of the files above, the only ones taken out of a model archive. */
        val REQUIRED_NAMES = ModelFiles(File("")).all.map { it.name }.toSet()
    }
}

/**
 * Parakeet on the phone through sherpa-onnx. A recorded file is cut into pieces of speech by the Silero voice detector.
 * [recognizerLock] guards the one loaded model and is held for one piece of speech at a time, so a spoken tag or the
 * live preview waits for one piece and not for a whole note.
 */
internal class ParakeetEngine(private val context: Context, private val models: ModelManager) : SpeechEngine {
    private val recognizerLock = Mutex()

    /** Guarded by [recognizerLock]. */
    private var recognizer: OfflineRecognizer? = null

    override fun ready() = models.state.value is ModelState.Ready

    override suspend fun transcribe(speech: Speech): TranscriptResult = recognizerLock.withLock {
        val loaded = recognizer ?: run {
            // The model can be deleted between two pieces of a note, and loading missing files can stop the app.
            if (!ready()) throw TranscriptionStopped("The transcription model is not on this phone")
            createRecognizer(models.files).also { recognizer = it }
        }
        read(loaded, speech)
    }

    override suspend fun transcribe(pcm: File, beforeEachPiece: () -> Unit): TranscriptResult = withContext(Dispatchers.Default) {
        newSpeechCutter(context).use { cutter ->
            transcribeSpeech(pcm, cutter) { speech ->
                beforeEachPiece()
                transcribe(speech)
            }
        }
    }

    override suspend fun release(whileReleased: () -> Unit) = recognizerLock.withLock {
        recognizer?.release()
        recognizer = null
        whileReleased()
    }

    /** Reads one piece of speech: its words, timed from the start of the recording, and its language when the model gives one. */
    private fun read(recognizer: OfflineRecognizer, speech: Speech): TranscriptResult {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(speech.samples, AudioConfig.SAMPLE_RATE)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            val words = WordTimings.fromTokens(result.tokens.toList(), result.timestamps, result.durations, speech.startMs, speech.endMs)
            return TranscriptResult(words, result.lang.takeIf { it.isNotBlank() })
        } finally {
            stream.release()
        }
    }

    private fun createRecognizer(files: ModelFiles): OfflineRecognizer {
        val transducer = OfflineTransducerModelConfig().apply {
            encoder = files.encoder.path
            decoder = files.decoder.path
            joiner = files.joiner.path
        }
        val model = OfflineModelConfig().apply {
            this.transducer = transducer
            tokens = files.tokens.path
            numThreads = THREADS
            provider = "cpu"
            modelType = "nemo_transducer"
        }
        val config = OfflineRecognizerConfig().apply {
            modelConfig = model
            decodingMethod = "greedy_search"
        }
        return OfflineRecognizer(null, config)
    }

    private companion object {
        const val THREADS = 4
    }
}

/**
 * The voice detector for one recording or one file, with the same settings for the saved transcript and the live one.
 * Pieces of speech are cut by [SmoothedCutter] over the Silero detector. When the gain is on, quiet speech is lifted
 * before the detector and the speech model see it.
 */
internal fun newSpeechCutter(context: Context, tuning: AudioTuning = Tuning.current): SpeechCutter {
    val smoothed = SmoothedCutter(SileroFlag(context, tuning.vadThreshold), tuning)
    return if (tuning.gainOn) GainedCutter(smoothed, AutoGain(tuning)) else smoothed
}

/**
 * The Silero voice detector as one yes or no per block. The detector's own minimum durations are made as short as they
 * go, so the answer is the raw one and [SmoothedCutter] does the smoothing.
 */
internal class SileroFlag(context: Context, threshold: Float) : SpeechFlag {
    private val vad = Vad(context.assets, vadConfig(threshold))

    override fun isSpeech(window: FloatArray): Boolean {
        vad.acceptWaveform(window)
        // The pieces the detector closes itself are not used.
        while (!vad.empty()) vad.pop()
        return vad.isSpeechDetected()
    }

    override fun close() = vad.release()

    private companion object {
        const val VAD_ASSET = "silero_vad.onnx"
        const val VAD_MIN_DURATION_S = 0.03f
        const val VAD_MAX_SPEECH_S = 20f

        fun vadConfig(threshold: Float): VadModelConfig {
            val silero = SileroVadModelConfig().apply {
                model = VAD_ASSET
                this.threshold = threshold
                minSilenceDuration = VAD_MIN_DURATION_S
                minSpeechDuration = VAD_MIN_DURATION_S
                maxSpeechDuration = VAD_MAX_SPEECH_S
                windowSize = SpeechCutter.WINDOW
            }
            return VadModelConfig().apply {
                sileroVadModelConfig = silero
                sampleRate = AudioConfig.SAMPLE_RATE
                numThreads = 1
                provider = "cpu"
            }
        }
    }
}
