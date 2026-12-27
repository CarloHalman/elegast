package nl.elegast.core.bench

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.elegast.core.internal.AudioTuning
import nl.elegast.core.internal.ReadStats
import nl.elegast.core.internal.SpeechProbe
import nl.elegast.core.internal.Tuning

/** Records every reading of the speech engine in the bench build, and keeps the tuning the owner chose. */
internal object BenchProbe : SpeechProbe {
    private const val MAX_RECORDS = 2000
    private const val PREFS = "elegast_bench"

    private val mutableRecords = MutableStateFlow<List<BenchRecord>>(emptyList())
    val records: StateFlow<List<BenchRecord>> = mutableRecords

    private val mutableTuning = MutableStateFlow(tuningOf(AudioTuning()))
    val tuning: StateFlow<BenchTuning> = mutableTuning

    @Volatile
    private var appContext: Context? = null

    /** True while the re-read test runs: its readings are reported by the test itself. */
    @Volatile
    var muted = false

    /** Loads the saved tuning and applies it. Called when the core starts, before any recording. */
    fun install(context: Context): SpeechProbe {
        appContext = context.applicationContext
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val defaults = AudioTuning()
        apply(
            defaults.copy(
                vadThreshold = prefs.getFloat("vad_threshold", defaults.vadThreshold),
                preRollMs = prefs.getInt("pre_roll_ms", defaults.preRollMs),
                onsetMs = prefs.getInt("onset_ms", defaults.onsetMs),
                hangoverMs = prefs.getInt("hangover_ms", defaults.hangoverMs),
                gainOn = prefs.getBoolean("gain_on", defaults.gainOn),
            ),
            prefs.getInt("speech_threads", Tuning.DEFAULT_SPEECH_THREADS),
        )
        return this
    }

    fun setTuning(context: Context, value: BenchTuning) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("vad_threshold", value.vadThreshold)
            .putInt("pre_roll_ms", value.preRollMs)
            .putInt("onset_ms", value.onsetMs)
            .putInt("hangover_ms", value.hangoverMs)
            .putBoolean("gain_on", value.gainOn)
            .putInt("speech_threads", value.speechThreads)
            .apply()
        apply(Tuning.current.copy(vadThreshold = value.vadThreshold, preRollMs = value.preRollMs, onsetMs = value.onsetMs, hangoverMs = value.hangoverMs, gainOn = value.gainOn), value.speechThreads)
    }

    private fun apply(value: AudioTuning, speechThreads: Int) {
        Tuning.current = value
        Tuning.speechThreads = speechThreads
        mutableTuning.value = tuningOf(value, speechThreads)
    }

    private fun tuningOf(t: AudioTuning, speechThreads: Int = Tuning.DEFAULT_SPEECH_THREADS) =
        BenchTuning(t.vadThreshold, t.preRollMs, t.onsetMs, t.hangoverMs, t.gainOn, speechThreads)

    fun clear() {
        mutableRecords.value = emptyList()
    }

    override fun read(stats: ReadStats) {
        if (muted || stats.audioMs <= 0) return
        val context = appContext
        val audioSeconds = stats.audioMs / 1000.0
        val record = BenchRecord(
            atMillis = System.currentTimeMillis(),
            kind = stats.kind,
            modelId = stats.modelId,
            audioSeconds = audioSeconds,
            modelLoadMs = stats.modelLoadMs,
            decodeMs = stats.decodeMs,
            wallMs = stats.wallMs,
            realTimeFactor = stats.decodeMs / 1000.0 / audioSeconds,
            threads = stats.threads,
            peakMemoryMb = SystemStats.peakMemoryMb(),
            memoryMb = SystemStats.memoryMb(),
            batteryTempC = context?.let(SystemStats::batteryTempC),
            thermalStatus = context?.let(SystemStats::thermalStatus),
            tuning = mutableTuning.value.label,
        )
        mutableRecords.value = (mutableRecords.value + record).takeLast(MAX_RECORDS)
    }
}
