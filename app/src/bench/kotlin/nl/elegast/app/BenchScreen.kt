package nl.elegast.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.elegast.core.bench.Bench
import nl.elegast.core.bench.BenchRecord
import nl.elegast.core.bench.BenchTuning
import nl.elegast.core.bench.Reread
import nl.elegast.core.bench.RereadReport

/**
 * The bench screen: the tuning of the far microphone handling, the re-read test, the timing of every reading since the
 * app started, and the export of all of it as JSON. It exists in the bench build only. Plain Material 3 on purpose.
 */
@Composable
fun BenchScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val bench = remember { Bench.get(context) }
    val tuning by bench.tuning.collectAsStateWithLifecycle()
    val records by bench.records.collectAsStateWithLifecycle()
    var report by remember { mutableStateOf(bench.lastReread()) }
    var progress by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    SettingsPage("Bench", onBack) {
        TuningControls(tuning, bench::setTuning)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Re-read test")
            Text("Re-reads the newest saved recording as if every second during recording: the last 3, 5 and 10 seconds, timed.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = running == null,
                    onClick = {
                        message = null
                        running = scope.launch {
                            try {
                                report = bench.runReread { progress = it }
                            } catch (e: CancellationException) {
                                throw e
                            } finally {
                                progress = null
                                running = null
                            }
                        }
                    },
                ) { Text("Run") }
                OutlinedButton(enabled = running != null, onClick = { running?.cancel() }) { Text("Stop") }
            }
            progress?.let { Text(it) }
            report?.let { RereadResult(it) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { message = share(context, bench) } }) { Text("Share JSON") }
                OutlinedButton(onClick = { bench.clear(); report = null }) { Text("Clear") }
            }
            message?.let { Text(it) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Live words in real recordings")
            val live = remember(records) { Reread.summarizeLive(records) }
            if (live == null) {
                Text("No re-read yet. Record a note with Live words on.")
            } else {
                Text(
                    "${live.points} re-reads of about ${live.windowSeconds} s: median ${live.medianMs.roundToInt()} ms, p95 ${live.p95Ms.roundToInt()} ms, " +
                        "max ${live.maxMs.roundToInt()} ms, ${if (live.keepsUp) "keeps up every second" else "falls behind"}",
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Readings since the app started: ${records.size}")
            records.takeLast(15).reversed().forEach { Text(describe(it)) }
        }
    }
}

@Composable
private fun TuningControls(tuning: BenchTuning, change: (BenchTuning) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Far microphone tuning, from the next recording on")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Automatic gain")
            Switch(tuning.gainOn, { change(tuning.copy(gainOn = it)) })
        }
        Labelled("Voice threshold %.2f".format(Locale.ROOT, tuning.vadThreshold)) {
            Slider(tuning.vadThreshold, { change(tuning.copy(vadThreshold = (it * 20).roundToInt() / 20f)) }, valueRange = 0.1f..0.8f, steps = 13)
        }
        Labelled("Pre-roll ${tuning.preRollMs} ms") {
            Slider(tuning.preRollMs.toFloat(), { change(tuning.copy(preRollMs = (it / 50).roundToInt() * 50)) }, valueRange = 0f..800f, steps = 15)
        }
        Labelled("Onset ${tuning.onsetMs} ms") {
            Slider(tuning.onsetMs.toFloat(), { change(tuning.copy(onsetMs = (it / 30).roundToInt() * 30)) }, valueRange = 0f..240f, steps = 7)
        }
        Labelled("Hangover ${tuning.hangoverMs} ms") {
            Slider(tuning.hangoverMs.toFloat(), { change(tuning.copy(hangoverMs = (it / 50).roundToInt() * 50)) }, valueRange = 100f..1000f, steps = 17)
        }
        Labelled("Speech threads ${tuning.speechThreads}, from the next reading on") {
            Slider(tuning.speechThreads.toFloat(), { change(tuning.copy(speechThreads = it.roundToInt())) }, valueRange = 2f..8f, steps = 5)
        }
        OutlinedButton(onClick = { change(BenchTuning(0.3f, 450, 60, 450, true)) }) { Text("Defaults") }
    }
}

@Composable
private fun Labelled(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label)
        content()
    }
}

@Composable
private fun RereadResult(report: RereadReport) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (report.error != null) {
            Text(report.error!!)
            return
        }
        Text("${"%.0f".format(Locale.ROOT, report.audioSeconds)} s recording, ${report.threads} threads, first reading ${report.warmupMs} ms, settings ${report.tuning}")
        report.stats.forEach {
            Text(
                "Last ${it.windowSeconds} s, ${it.points} readings: mean ${it.meanMs.roundToInt()} ms, p95 ${it.p95Ms.roundToInt()} ms, max ${it.maxMs.roundToInt()} ms, " +
                    "RTF ${"%.2f".format(Locale.ROOT, it.realTimeFactor)}, ${if (it.keepsUp) "keeps up every second" else "falls behind"}",
            )
        }
        Text("Memory peak ${report.peakMemoryMb?.roundToInt() ?: "?"} MB, battery ${report.batteryTempBeforeC ?: "?"} to ${report.batteryTempAfterC ?: "?"} C")
    }
}

private fun describe(r: BenchRecord): String =
    "${r.kind} ${"%.1f".format(Locale.ROOT, r.audioSeconds)} s: decode ${r.decodeMs} ms, RTF ${"%.2f".format(Locale.ROOT, r.realTimeFactor)}, " +
        "load ${r.modelLoadMs} ms, peak ${r.peakMemoryMb?.roundToInt() ?: "?"} MB, ${r.batteryTempC ?: "?"} C"

/** Opens the share sheet with the JSON. Returns a sentence when nothing could be shared. */
private suspend fun share(context: Context, bench: Bench): String? {
    val export = bench.export()
    val uri = export.uri ?: return export.errors.joinToString("; ").ifEmpty { "Nothing was exported" }
    val intent = shareIntent(export, Uri.parse(uri), "Export notes")
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    return null
}
