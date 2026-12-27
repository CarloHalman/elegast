package nl.elegast.core.bench

/** The settings of the far microphone handling that the bench build can change. The normal build always uses the defaults. */
data class BenchTuning(
    val vadThreshold: Float,
    val preRollMs: Int,
    val onsetMs: Int,
    val hangoverMs: Int,
    val gainOn: Boolean,
    /** The threads the speech model reads with, to time other counts than the normal 4. */
    val speechThreads: Int = nl.elegast.core.internal.Tuning.DEFAULT_SPEECH_THREADS,
) {
    /** A short text that names the settings, kept in every record so two runs can be compared. */
    val label: String get() = "thr%.2f pre%d on%d hang%d %s".format(java.util.Locale.ROOT, vadThreshold, preRollMs, onsetMs, hangoverMs, if (gainOn) "gain" else "nogain")
}

/** One timed reading, recorded while the app ran. */
data class BenchRecord(
    val atMillis: Long,
    /** `note` for a whole recorded file, `piece` for one piece of speech. */
    val kind: String,
    val modelId: String,
    val audioSeconds: Double,
    val modelLoadMs: Long,
    val decodeMs: Long,
    val wallMs: Long,
    /** Decode time divided by audio time. Under 1 is faster than real time. */
    val realTimeFactor: Double,
    val threads: Int,
    /** The most memory the process held, in megabytes. */
    val peakMemoryMb: Double?,
    val memoryMb: Double?,
    val batteryTempC: Float?,
    val thermalStatus: Int?,
    val tuning: String,
)

/** The outcome of the re-read test. [error] says why nothing ran. */
data class RereadReport(
    val atMillis: Long,
    val noteId: String?,
    val audioSeconds: Double,
    val modelId: String,
    val threads: Int,
    /** The first reading, with the model load when the model was not loaded yet. */
    val warmupMs: Long,
    val stats: List<RereadStat>,
    val peakMemoryMb: Double?,
    val batteryTempBeforeC: Float?,
    val batteryTempAfterC: Float?,
    val tuning: String,
    val error: String? = null,
)
