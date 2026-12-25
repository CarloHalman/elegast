package nl.voicenotes.core.internal

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeechSegment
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

/** Turns a PCM recording into timed words: a voice detector cuts it into speech, the recogniser reads each cut. */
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

    fun transcribe(pcm: File): TranscriptResult {
        val recognizer = recognizer()
        val vad = Vad(context.assets, vadConfig())
        val words = ArrayList<Word>()
        var language: String? = null

        fun drain() {
            while (!vad.empty()) {
                val segment = vad.front()
                vad.pop()
                val result = decode(recognizer, segment)
                words.addAll(result.words)
                if (language == null) language = result.language
            }
        }

        try {
            // The voice detector must get blocks of exactly its window size: larger blocks make it miss pauses.
            AudioFiles.readFloats(pcm, VAD_WINDOW) { block, n ->
                vad.acceptWaveform(if (n == block.size) block else block.copyOf(n))
                drain()
            }
            vad.flush()
            drain()
        } finally {
            vad.release()
        }
        return TranscriptResult(words, language)
    }

    private fun decode(recognizer: OfflineRecognizer, segment: SpeechSegment): TranscriptResult {
        val startMs = segment.start * 1000 / AudioConfig.SAMPLE_RATE
        val endMs = startMs + segment.samples.size * 1000L / AudioConfig.SAMPLE_RATE
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(segment.samples, AudioConfig.SAMPLE_RATE)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            val words = WordTimings.fromTokens(result.tokens.toList(), result.timestamps, result.durations, startMs, endMs)
            return TranscriptResult(words, result.lang.takeIf { it.isNotBlank() })
        } finally {
            stream.release()
        }
    }

    private fun vadConfig(): VadModelConfig {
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

    override fun close() {
        recognizer?.release()
        recognizer = null
    }

    private companion object {
        const val VAD_ASSET = "silero_vad.onnx"
        const val VAD_WINDOW = 512
        const val THREADS = 4
        const val VAD_THRESHOLD = 0.5f
        const val VAD_MIN_SILENCE_S = 0.5f
        const val VAD_MIN_SPEECH_S = 0.25f
        const val VAD_MAX_SPEECH_S = 20f
    }
}
