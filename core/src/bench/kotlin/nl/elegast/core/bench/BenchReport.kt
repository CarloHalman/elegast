package nl.elegast.core.bench

/** The JSON of the bench export. Pure, so it is checked on the JVM. */
internal object BenchReport {
    fun toJson(
        exportedAtMillis: Long,
        device: Map<String, Any?>,
        tuning: BenchTuning,
        records: List<BenchRecord>,
        rereads: List<RereadReport>,
    ): String = Json.write(
        mapOf(
            "exportedAtMillis" to exportedAtMillis,
            "device" to device,
            "tuning" to mapOf(
                "vadThreshold" to tuning.vadThreshold,
                "preRollMs" to tuning.preRollMs,
                "onsetMs" to tuning.onsetMs,
                "hangoverMs" to tuning.hangoverMs,
                "gainOn" to tuning.gainOn,
            ),
            "records" to records.map(::record),
            "liveWords" to Reread.summarizeLive(records)?.let(::stat),
            "rereads" to rereads.map(::reread),
        ),
    ) + "\n"

    private fun record(r: BenchRecord) = mapOf(
        "atMillis" to r.atMillis,
        "kind" to r.kind,
        "model" to r.modelId,
        "audioSeconds" to r.audioSeconds,
        "modelLoadMs" to r.modelLoadMs,
        "decodeMs" to r.decodeMs,
        "wallMs" to r.wallMs,
        "realTimeFactor" to r.realTimeFactor,
        "threads" to r.threads,
        "peakMemoryMb" to r.peakMemoryMb,
        "memoryMb" to r.memoryMb,
        "batteryTempC" to r.batteryTempC,
        "thermalStatus" to r.thermalStatus,
        "tuning" to r.tuning,
    )

    private fun reread(r: RereadReport) = mapOf(
        "atMillis" to r.atMillis,
        "noteId" to r.noteId,
        "audioSeconds" to r.audioSeconds,
        "model" to r.modelId,
        "threads" to r.threads,
        "warmupMs" to r.warmupMs,
        "peakMemoryMb" to r.peakMemoryMb,
        "batteryTempBeforeC" to r.batteryTempBeforeC,
        "batteryTempAfterC" to r.batteryTempAfterC,
        "tuning" to r.tuning,
        "error" to r.error,
        "windows" to r.stats.map(::stat),
    )

    private fun stat(s: RereadStat) = mapOf(
        "windowSeconds" to s.windowSeconds,
        "points" to s.points,
        "meanMs" to s.meanMs,
        "medianMs" to s.medianMs,
        "p95Ms" to s.p95Ms,
        "maxMs" to s.maxMs,
        "realTimeFactor" to s.realTimeFactor,
        "dutyCycle" to s.dutyCycle,
        "keepsUp" to s.keepsUp,
    )
}
