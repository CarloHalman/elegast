package nl.elegast.core.bench

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import nl.elegast.core.ShareExport
import nl.elegast.core.internal.AudioConfig
import nl.elegast.core.internal.AudioFiles
import nl.elegast.core.internal.AutoGain
import nl.elegast.core.internal.Engine
import nl.elegast.core.internal.ShareExporter
import nl.elegast.core.internal.Speech
import nl.elegast.core.internal.SpeechCutter
import nl.elegast.core.internal.Tuning
import kotlin.coroutines.coroutineContext

/**
 * What the bench build adds: timing of every reading, the tuning of the far microphone handling, and the re-read test.
 * This file and everything in `core/src/bench` is in the bench build only.
 */
class Bench private constructor(private val context: Context) {
    /** Every reading since the app started, newest last. */
    val records: StateFlow<List<BenchRecord>> = BenchProbe.records

    val tuning: StateFlow<BenchTuning> = BenchProbe.tuning

    /** Applies from the next recording or reading on, and is kept for the next start. */
    fun setTuning(value: BenchTuning) = BenchProbe.setTuning(context, value)

    fun clear() {
        BenchProbe.clear()
        lastReread = null
    }

    @Volatile
    private var lastReread: RereadReport? = null

    /**
     * Re-reads the end of the newest saved recording as if during recording, once a second, for the last 3, 5 and 10
     * seconds, and times each reading. [onProgress] gets a short line for the screen. Everything is read through the one
     * speech engine, so run it while nothing records.
     */
    suspend fun runReread(onProgress: (String) -> Unit): RereadReport = withContext(Dispatchers.Default) {
        val engine = Engine.get(context)
        val tuningLabel = BenchProbe.tuning.value.label
        val modelId = engine.benchModels.activeId
        val before = SystemStats.batteryTempC(context)
        fun failed(message: String) = RereadReport(System.currentTimeMillis(), null, 0.0, modelId, 0, 0, emptyList(), null, before, before, tuningLabel, message)
            .also { lastReread = it }

        if (engine.benchModels.states.value[modelId] !is nl.elegast.core.ModelState.Ready) return@withContext failed("The transcription model is not on this phone")
        val note = engine.benchNotes.getAllNotes()
            .sortedByDescending { it.createdAt }
            .firstOrNull { n -> listOfNotNull(n.pcmPath, n.audioPath).any { File(it).isFile } }
            ?: return@withContext failed("There is no saved recording to read")
        onProgress("Loading the recording")
        val samples = loadSamples(note.pcmPath?.let(::File)?.takeIf { it.isFile }, note.audioPath?.let(::File)?.takeIf { it.isFile })
        if (samples.size < AudioConfig.SAMPLE_RATE) return@withContext failed("The newest recording is shorter than a second")
        // The reading sees what it sees while recording: the gain first, over the whole recording in order.
        val tuned = Tuning.current
        if (tuned.gainOn) {
            val gain = AutoGain(tuned)
            var at = 0
            while (at < samples.size) {
                val n = minOf(SpeechCutter.WINDOW, samples.size - at)
                val block = samples.copyOfRange(at, at + n)
                gain.process(block, n)
                block.copyInto(samples, at)
                at += n
            }
        }
        val totalSeconds = samples.size / AudioConfig.SAMPLE_RATE
        val speech = engine.benchSpeech
        val results = ArrayList<RereadStat>()
        BenchProbe.muted = true
        try {
            SystemStats.resetPeak()
            onProgress("Warming up")
            val warmStart = System.nanoTime()
            speech.transcribe(slice(samples, 0, minOf(totalSeconds, 3)))
            val warmupMs = (System.nanoTime() - warmStart) / 1_000_000
            for (window in Reread.WINDOWS_SECONDS) {
                val points = Reread.points(totalSeconds, window)
                val times = ArrayList<Long>()
                for ((i, end) in points.withIndex()) {
                    coroutineContext.ensureActive()
                    onProgress("Last $window s: ${i + 1} of ${points.size}")
                    val piece = slice(samples, maxOf(0, end - window), end)
                    val started = System.nanoTime()
                    speech.transcribe(piece)
                    times += (System.nanoTime() - started) / 1_000_000
                }
                if (times.isNotEmpty()) results += Reread.summarize(window, times)
            }
            RereadReport(
                System.currentTimeMillis(), note.id, samples.size.toDouble() / AudioConfig.SAMPLE_RATE, modelId, THREADS, warmupMs, results,
                SystemStats.peakMemoryMb(), before, SystemStats.batteryTempC(context), tuningLabel,
            ).also { lastReread = it }
        } finally {
            BenchProbe.muted = false
        }
    }

    /** The report of the last re-read test of this run, or null. */
    fun lastReread(): RereadReport? = lastReread

    /** Writes the records and the last re-read report as JSON into the share folder and gives out a content URI. */
    suspend fun export(): ShareExport = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val name = "elegast-bench-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(now)) + ".json"
        val json = BenchReport.toJson(now, SystemStats.device(context), BenchProbe.tuning.value, BenchProbe.records.value, listOfNotNull(lastReread))
        try {
            val folder = File(context.cacheDir, ShareExporter.FOLDER)
            folder.deleteRecursively()
            folder.mkdirs()
            val target = File(folder, name)
            target.writeText(json)
            val uri = FileProvider.getUriForFile(context, ShareExporter.authority(context), target)
            ShareExport(uri.toString(), "application/json", name, emptyList())
        } catch (e: Exception) {
            ShareExport(null, "application/json", name, listOf(e.message ?: e.javaClass.simpleName))
        }
    }

    /** The recording as floats, at most [MAX_SECONDS] seconds. The raw file is used when it is there, else the kept audio is decoded. */
    private fun loadSamples(pcm: File?, audio: File?): FloatArray {
        val decoded = if (pcm == null) File(context.cacheDir, "bench-decoded.pcm") else null
        try {
            val source = pcm ?: decoded!!.also { AudioFiles.toPcm(audio!!, it) }
            val out = FloatArray(minOf(source.length() / 2, MAX_SECONDS.toLong() * AudioConfig.SAMPLE_RATE).toInt())
            var at = 0
            AudioFiles.readFloats(source, SpeechCutter.WINDOW) { block, n ->
                val take = minOf(n, out.size - at)
                if (take > 0) block.copyInto(out, at, 0, take)
                at += take
            }
            return out
        } finally {
            decoded?.delete()
        }
    }

    private fun slice(samples: FloatArray, fromSecond: Int, toSecond: Int): Speech {
        val from = fromSecond * AudioConfig.SAMPLE_RATE
        val to = minOf(samples.size, toSecond * AudioConfig.SAMPLE_RATE)
        return Speech(from.toLong(), samples.copyOfRange(from, to))
    }

    companion object {
        private const val THREADS = 4
        private const val MAX_SECONDS = 300

        @Volatile
        private var instance: Bench? = null

        fun get(context: Context): Bench = instance ?: synchronized(this) {
            instance ?: Bench(context.applicationContext).also { instance = it }
        }
    }
}
