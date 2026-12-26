package nl.elegast.core.bench

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

/** Memory and temperature of the phone, read from the system. A value that cannot be read is null. */
internal object SystemStats {
    /** The value in kilobytes of a line such as `VmHWM:   123456 kB` in the text of `/proc/self/status`, or null. */
    fun statusKb(status: String, key: String): Long? =
        status.lineSequence().firstOrNull { it.startsWith("$key:") }?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()

    private fun status(): String? = try {
        File("/proc/self/status").readText()
    } catch (e: Exception) {
        null
    }

    /** The most memory the process held at once, in megabytes, since the process started or since [resetPeak]. */
    fun peakMemoryMb(): Double? = status()?.let { statusKb(it, "VmHWM") }?.let { it / 1024.0 }

    /** The memory the process holds now, in megabytes. */
    fun memoryMb(): Double? = status()?.let { statusKb(it, "VmRSS") }?.let { it / 1024.0 }

    /** Starts the peak again from the memory held now. Linux allows this for the own process; the phone may refuse. */
    fun resetPeak(): Boolean = try {
        File("/proc/self/clear_refs").writeText("5")
        true
    } catch (e: Exception) {
        false
    }

    /** The battery temperature in degrees Celsius, which follows the heat of the phone, or null. */
    fun batteryTempC(context: Context): Float? {
        val intent: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (tenths == Int.MIN_VALUE) null else tenths / 10f
    }

    /** The thermal state from 0 (none) to 6 (shutdown) as Android reports it, or null. */
    fun thermalStatus(context: Context): Int? = try {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
    } catch (e: Exception) {
        null
    }

    fun device(context: Context): Map<String, Any?> = mapOf(
        "manufacturer" to Build.MANUFACTURER,
        "model" to Build.MODEL,
        "soc" to if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null,
        "android" to Build.VERSION.SDK_INT,
        "abi" to Build.SUPPORTED_ABIS.firstOrNull(),
        "cores" to Runtime.getRuntime().availableProcessors(),
    )
}
