package nl.elegast.core.internal

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.io.File

internal data class TranscriptResult(val words: List<Word>, val language: String?)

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
        val REQUIRED_NAMES = setOf("encoder.int8.onnx", "encoder.int8.weights", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
}

/** Reads pieces of speech into timed words with the recogniser. [transcribeSpeech] cuts a recording into those pieces. */
internal class Transcriber(private val context: Context, private val files: ModelFiles) : Closeable {
    private var recognizer: OfflineRecognizer? = null

    private fun recognizer(): OfflineRecognizer = recognizer ?: createRecognizer().also { recognizer = it }

    private fun createRecognizer(): OfflineRecognizer {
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

    /** Reads one piece of speech: its words, timed from the start of the recording, and its language when the model gives one. */
    fun read(speech: Speech): TranscriptResult {
        val recognizer = recognizer()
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

    override fun close() {
        recognizer?.release()
        recognizer = null
    }

    companion object {
        private const val VAD_ASSET = "silero_vad.onnx"
        private const val VAD_WINDOW = SpeechCutter.WINDOW
        private const val THREADS = 4
        private const val VAD_THRESHOLD = 0.5f
        private const val VAD_MIN_SILENCE_S = 0.5f
        private const val VAD_MIN_SPEECH_S = 0.25f
        private const val VAD_MAX_SPEECH_S = 20f

        /** The voice detector settings, the same for the saved transcript and the live one. */
        fun vadConfig(): VadModelConfig {
            val silero = SileroVadModelConfig().apply {
                model = VAD_ASSET
                threshold = VAD_THRESHOLD
                minSilenceDuration = VAD_MIN_SILENCE_S
                minSpeechDuration = VAD_MIN_SPEECH_S
                maxSpeechDuration = VAD_MAX_SPEECH_S
                windowSize = VAD_WINDOW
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

/** The Silero voice detector of the live transcript, with the settings of the saved transcript. */
internal class SileroCutter(context: Context) : SpeechCutter {
    private val vad = Vad(context.assets, Transcriber.vadConfig())

    override fun accept(window: FloatArray) = vad.acceptWaveform(window)

    override fun next(): Speech? {
        if (vad.empty()) return null
        val segment = vad.front()
        vad.pop()
        return Speech(segment.start, segment.samples)
    }

    override fun flush() = vad.flush()

    override fun close() = vad.release()
}
