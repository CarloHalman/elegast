package nl.elegast.core.internal

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineCohereTranscribeModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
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

    /** Reads the tail of the piece that is still being spoken, for the live words. Timed apart from other pieces in the bench build. */
    suspend fun transcribeLive(speech: Speech): TranscriptResult = transcribe(speech)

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

    /**
     * Loads the active model for the live words ahead of the first piece, while [stillWanted] holds. Waits for a reading
     * that holds the model, never throws, and leaves the model loaded for the next reading.
     */
    suspend fun warmUp(stillWanted: () -> Boolean) {}
}

/**
 * The model one note is read with, fixed when its reading starts. When the active model is switched halfway, [check]
 * stops the reading: the note goes back to the queue and is read again from the start with the new model, so a note is
 * never read partly by one model and partly by another.
 */
internal class NoteModel(private val models: ModelManager, speechLanguage: String? = null) {
    val id: String = models.activeId

    /** The speech language setting when the note started: a change of it counts from the next note. */
    val chosenLanguage: String? = speechLanguage

    /** Throws [TranscriptionStopped] when the active model is no longer the one this note started with. */
    fun check() {
        if (models.activeId != id) throw TranscriptionStopped("The active transcription model changed while the note was read")
    }
}

/** The files of one unpacked model, in its own folder. The weights file must sit next to the encoder. */
internal class ModelFiles(val dir: File, val names: Set<String> = REQUIRED_NAMES) {
    constructor(dir: File, spec: ModelSpec) : this(dir, spec.files)

    val all get() = names.map { File(dir, it) }

    fun file(name: String) = File(dir, name)

    fun isComplete() = all.all { it.isFile && it.length() > 0 }

    fun sizeBytes() = all.sumOf { if (it.isFile) it.length() else 0L }

    companion object {
        /** The names of the files of Parakeet, the model every install starts with. */
        val REQUIRED_NAMES: Set<String> = ModelRegistry.PARAKEET_V3.files
    }
}

/**
 * The speech model on the phone through sherpa-onnx, built from the description of the active model. A recorded file is
 * cut into pieces of speech by the Silero voice detector. [recognizerLock] guards the one loaded model and is held for one
 * piece of speech at a time, so a spoken tag or the live preview waits for one piece and not for a whole note. When the
 * active model changes, the next piece loads the new one, and so it does when the language it is told to read changes.
 * [language] gives the speech language setting (null is the phone's) and [phoneLanguage] the phone's. Each reading is timed and handed to [probe], which does
 * nothing outside the bench build.
 */
internal class SherpaEngine(
    private val context: Context,
    private val models: ModelManager,
    private val probe: SpeechProbe = SpeechProbe.None,
    private val language: () -> String? = { null },
    private val phoneLanguage: () -> String = { Locale.getDefault().language },
    private val loader: RecognizerLoader = RecognizerLoader(::sherpaRecognizer),
    private val newCutter: () -> SpeechCutter = { newSpeechCutter(context) },
) : SpeechEngine {
    private val recognizerLock = Mutex()

    /** Guarded by [recognizerLock]. */
    private var recognizer: Recognizer? = null

    /**
     * The recorded notes being read now. Between two pieces of a note the lock is free, and a warm up then would swap in
     * the model and language of the live words, which the note loads back at its next piece.
     */
    private val notesReading = AtomicInteger()

    /** Guarded by [recognizerLock]: the id of the model that [recognizer] holds, with the language it was told and its threads. */
    private var loadedKey: String? = null

    /** Guarded by [recognizerLock]: the threads [recognizer] reads with. */
    private var loadedThreads = Tuning.DEFAULT_SPEECH_THREADS

    override fun ready() = models.state.value is ModelState.Ready

    /** One piece read, with the time the model took to load for it (0 when it was loaded already) and the time it took to decode. */
    private class Timed(val result: TranscriptResult, val modelId: String, val loadMs: Long, val decodeMs: Long, val threads: Int)

    /** Reads one piece with the active model, or with the model of [note] and only that one when a note is read. */
    private suspend fun timed(speech: Speech, note: NoteModel? = null): Timed = recognizerLock.withLock {
        note?.check()
        val spec = note?.let { models.specOf(it.id) } ?: models.spec
        // A note keeps the language it started with; a spoken tag or a live preview reads with the setting as it is now.
        val told = SpeechLanguage.forModel(spec, if (note != null) note.chosenLanguage else language(), phoneLanguage())
        val (loaded, loadMs) = loadedFor(spec, told)
        val started = System.nanoTime()
        val result = loaded.read(speech)
        Timed(result, spec.id, loadMs, millisSince(started), loadedThreads)
    }

    /**
     * Guarded by [recognizerLock]: the recognizer of [spec] told [told], loaded first when none or another one is held,
     * with the time the load took (0 when it was loaded already).
     */
    private fun loadedFor(spec: ModelSpec, told: String): Pair<Recognizer, Long> {
        val threads = Tuning.speechThreads
        val key = "${spec.id}/$told/$threads"
        recognizer?.takeIf { loadedKey == key }?.let { return it to 0L }
        recognizer?.release()
        recognizer = null
        loadedKey = null
        // The model can be deleted between two pieces of a note, and loading missing files can stop the app.
        if (models.states.value[spec.id] !is ModelState.Ready) throw TranscriptionStopped("The transcription model is not on this phone")
        val started = System.nanoTime()
        val created = loader.load(spec, models.filesOf(spec.id), told, threads)
        recognizer = created
        loadedKey = key
        loadedThreads = threads
        return created to millisSince(started)
    }

    /** Does nothing while a note is read: the queue holds the engine, and the note may use another model or language. */
    override suspend fun warmUp(stillWanted: () -> Boolean) {
        if (!ready() || notesReading.get() > 0) return
        try {
            recognizerLock.withLock {
                if (!stillWanted() || notesReading.get() > 0) return@withLock
                // The same model and language as a live reading, so the first live piece finds it loaded.
                val spec = models.spec
                loadedFor(spec, SpeechLanguage.forModel(spec, language(), phoneLanguage()))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(LOG_TAG, "The model loads at the first reading instead.", e)
        }
    }

    override suspend fun transcribe(speech: Speech): TranscriptResult = transcribe(speech, ReadStats.PIECE)

    override suspend fun transcribeLive(speech: Speech): TranscriptResult = transcribe(speech, ReadStats.LIVE)

    private suspend fun transcribe(speech: Speech, kind: String): TranscriptResult {
        val started = System.nanoTime()
        val piece = timed(speech)
        probe.read(ReadStats(kind, piece.modelId, speech.endMs - speech.startMs, millisSince(started), piece.decodeMs, piece.loadMs, piece.threads))
        return piece.result
    }

    override suspend fun transcribe(pcm: File, beforeEachPiece: () -> Unit): TranscriptResult = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        var decodeMs = 0L
        var loadMs = 0L
        val note = NoteModel(models, language())
        var modelId = note.id
        var threads = Tuning.speechThreads
        notesReading.incrementAndGet()
        val result = try {
            newCutter().use { cutter ->
                transcribeSpeech(pcm, cutter) { speech ->
                    beforeEachPiece()
                    val piece = timed(speech, note)
                    decodeMs += piece.decodeMs
                    loadMs += piece.loadMs
                    modelId = piece.modelId
                    threads = piece.threads
                    piece.result
                }
            }
        } finally {
            notesReading.decrementAndGet()
        }
        probe.read(ReadStats(ReadStats.NOTE, modelId, AudioFiles.durationMs(pcm.length() / 2), millisSince(started), decodeMs, loadMs, threads))
        result
    }

    override suspend fun release(whileReleased: () -> Unit) = recognizerLock.withLock {
        recognizer?.release()
        recognizer = null
        loadedKey = null
        whileReleased()
    }

    private fun millisSince(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000
}

/** One loaded model that reads one piece of speech at a time. [SherpaEngine] holds one at most. */
internal interface Recognizer {
    fun read(speech: Speech): TranscriptResult

    fun release()
}

/** Loads the recognizer of model [spec] from its [files], told the language [told], reading with [threads] threads. */
internal fun interface RecognizerLoader {
    fun load(spec: ModelSpec, files: ModelFiles, told: String, threads: Int): Recognizer
}

private class SherpaRecognizer(private val recognizer: OfflineRecognizer) : Recognizer {
    /** Reads one piece of speech: its words, timed from the start of the recording, and its language when the model gives one. */
    override fun read(speech: Speech): TranscriptResult {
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

    override fun release() = recognizer.release()
}

/** Loads the sherpa-onnx recognizer of [spec]: its engine kind decides the files and whether it is told a language. */
private fun sherpaRecognizer(spec: ModelSpec, files: ModelFiles, told: String, threads: Int): Recognizer {
    val model = when (spec.engine) {
        EngineKind.NEMO_TRANSDUCER -> OfflineModelConfig().apply {
            transducer = OfflineTransducerModelConfig().apply {
                encoder = files.file("encoder.int8.onnx").path
                decoder = files.file("decoder.int8.onnx").path
                joiner = files.file("joiner.int8.onnx").path
            }
            tokens = files.file("tokens.txt").path
            modelType = "nemo_transducer"
        }
        EngineKind.COHERE_TRANSCRIBE -> OfflineModelConfig().apply {
            cohereTranscribe = OfflineCohereTranscribeModelConfig().apply {
                encoder = files.file("cohere-encoder.int8.onnx").path
                decoder = files.file("cohere-decoder.int8.onnx").path
                // The model must be told the language: the chosen one, else the phone's when the model reads it.
                language = told
            }
            tokens = files.file("tokens.txt").path
        }
        EngineKind.WHISPER -> OfflineModelConfig().apply {
            whisper = OfflineWhisperModelConfig().apply {
                encoder = files.file("base-encoder.int8.onnx").path
                decoder = files.file("base-decoder.int8.onnx").path
                task = "transcribe"
                // Empty: the model finds the language itself.
                language = told
            }
            tokens = files.file("base-tokens.txt").path
        }
    }
    model.numThreads = threads
    model.provider = "cpu"
    val config = OfflineRecognizerConfig().apply {
        modelConfig = model
        decodingMethod = "greedy_search"
    }
    return SherpaRecognizer(OfflineRecognizer(null, config))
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
