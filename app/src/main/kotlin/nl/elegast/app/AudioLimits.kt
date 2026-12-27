package nl.elegast.app

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import android.content.Context
import android.text.format.Formatter

/** What the user typed in a limit field. An empty field means no limit. */
sealed interface LimitInput<out T> {
    data object NoLimit : LimitInput<Nothing>
    data object Invalid : LimitInput<Nothing>
    data class Value<T>(val value: T) : LimitInput<T>
}

/** Reading and comparing the audio storage limits. Only audio is ever deleted for a limit, never a transcript. */
object AudioLimits {
    /** A gigabyte as the phone shows it (`Formatter.formatShortFileSize`), so every size on the screen uses one unit. */
    const val BYTES_PER_GB = 1_000_000_000L

    /**
     * Gigabytes, a comma or a point for decimals, rounded to the two decimals [formatGb] shows. Empty is no limit, a
     * negative or unreadable number is invalid.
     */
    fun parseGb(text: String): LimitInput<Long> {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return LimitInput.NoLimit
        val gb = t.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }?.setScale(2, RoundingMode.HALF_UP) ?: return LimitInput.Invalid
        val bytes = gb.multiply(BigDecimal.valueOf(BYTES_PER_GB)).setScale(0, RoundingMode.HALF_UP)
        return if (bytes >= BigDecimal.valueOf(Long.MAX_VALUE)) LimitInput.Invalid else LimitInput.Value(bytes.toLong())
    }

    /** Whole months, at least 1. Empty is no limit. */
    fun parseMonths(text: String): LimitInput<Int> {
        val t = text.trim()
        if (t.isEmpty()) return LimitInput.NoLimit
        val months = t.toIntOrNull()?.takeIf { it >= 1 } ?: return LimitInput.Invalid
        return LimitInput.Value(months)
    }

    fun <T> LimitInput<T>.orNull(): T? = (this as? LimitInput.Value)?.value

    /** True when the new limits can delete audio that the old ones keep. A missing limit is the loosest. */
    fun isStricter(oldBytes: Long?, newBytes: Long?, oldMonths: Int?, newMonths: Int?): Boolean =
        tighter(oldBytes, newBytes) || tighter(oldMonths?.toLong(), newMonths?.toLong())

    private fun tighter(old: Long?, new: Long?): Boolean = new != null && (old == null || new < old)

    /** For example `10` or `0.5`. Empty for no limit. */
    fun formatGb(bytes: Long?): String =
        bytes?.let { String.format(Locale.ROOT, "%.2f", it.toDouble() / BYTES_PER_GB).trimEnd('0').trimEnd('.') }.orEmpty()

    /** A size in the units and the number format of the phone, for example `3.2 GB` or `640 MB`. */
    fun formatSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    /** How much of the size limit is in use, from 0 to 1. Null without a size limit. */
    fun usedFraction(bytes: Long, maxBytes: Long?): Float? = when {
        maxBytes == null -> null
        maxBytes <= 0 -> 1f
        else -> (bytes.toDouble() / maxBytes).toFloat().coerceIn(0f, 1f)
    }

    /** How many bytes of the kept audio a new size limit deletes, or null when it deletes none or there is no limit. */
    fun overLimit(inUse: Long?, newBytes: Long?): Long? =
        if (inUse != null && newBytes != null && inUse > newBytes) inUse - newBytes else null

    /** For example `10 GB, 6 months`. */
    fun summary(context: Context, bytes: Long?, months: Int?, keepNoAudio: Boolean): String {
        if (keepNoAudio) return context.getString(R.string.audio_not_kept)
        val size = bytes?.let { context.getString(R.string.limit_size_gb, formatGb(it)) } ?: context.getString(R.string.limit_no_size)
        val age = months?.let { context.resources.getQuantityString(R.plurals.limit_months, it, it) } ?: context.getString(R.string.limit_no_time)
        return context.getString(R.string.limit_summary, size, age)
    }
}
