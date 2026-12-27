package nl.elegast.core.internal

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.zip.ZipException
import javax.net.ssl.SSLException
import nl.elegast.core.FailureReason

/** A failure that knows its [reason]. The message is raw English for the log only. */
internal open class FailureException(val reason: FailureReason, message: String) : IOException(message)

/** Failure codes: telling one from an exception, and keeping one in the text column of a note. */
internal object Failures {
    /** The reason of [e], or [fallback] when it is none the core can tell apart. */
    fun reasonOf(e: Throwable, fallback: FailureReason = FailureReason.UNKNOWN): FailureReason {
        var cause: Throwable? = e
        var depth = 0
        while (cause != null && depth++ < 5) {
            when (cause) {
                is FailureException -> return cause.reason
                is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException, is SocketException -> return FailureReason.NO_NETWORK
                is SSLException -> return FailureReason.SERVER_ERROR
                is ZipException -> return FailureReason.BAD_DOWNLOAD
            }
            val text = cause.message.orEmpty()
            if (text.contains("No space left", ignoreCase = true) || text.contains("disk is full", ignoreCase = true)) return FailureReason.NO_SPACE
            cause = cause.cause
        }
        return fallback
    }

    /** The raw text of [e] for the log and the database. */
    fun rawOf(e: Throwable): String = e.message ?: e.javaClass.simpleName

    /** The text of a note's error column: the code, then the raw text. */
    fun store(reason: FailureReason, raw: String): String = "${reason.name}$SEPARATOR$raw"

    /** The error of a transcription that stopped the app [count] times. The screen counts with [countOfStored]. */
    fun crashed(count: Int): String = store(FailureReason.TRANSCRIPTION_CRASHED, "$CRASHED_TEXT $count times. Retry it, or delete the note.")

    /**
     * The reason inside [stored], null when there is no error. A text saved before the codes is told by its start; any
     * other one without a code is [FailureReason.UNKNOWN].
     */
    fun reasonOfStored(stored: String?): FailureReason? {
        if (stored == null) return null
        return coded(stored)?.first ?: LEGACY.firstOrNull { stored.startsWith(it.first) }?.second ?: FailureReason.UNKNOWN
    }

    /** How many times the transcription stopped the app, for a [FailureReason.TRANSCRIPTION_CRASHED] error, else 0. */
    fun countOfStored(stored: String?): Int {
        if (stored == null || reasonOfStored(stored) != FailureReason.TRANSCRIPTION_CRASHED) return 0
        return COUNT.find(stored)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    /** The raw text inside [stored] without its code. */
    fun rawOfStored(stored: String?): String? = stored?.let { coded(it)?.second ?: it }

    private fun coded(stored: String): Pair<FailureReason, String>? {
        val at = stored.indexOf(SEPARATOR)
        if (at <= 0) return null
        val reason = FailureReason.entries.firstOrNull { it.name == stored.substring(0, at) } ?: return null
        return reason to stored.substring(at + SEPARATOR.length)
    }

    private const val SEPARATOR = ": "

    /** The raw text of a meeting saved without speaker labels. The note pipeline writes the same words. */
    private const val NO_LABELS_TEXT = "The text has no speaker labels"
    private const val CRASHED_TEXT = "The transcription stopped the app"
    private val COUNT = Regex("$CRASHED_TEXT (\\d+) times")

    /** Texts saved without a code before the codes existed, and the code each one gets. */
    private val LEGACY = listOf(NO_LABELS_TEXT to FailureReason.NO_SPEAKER_LABELS, CRASHED_TEXT to FailureReason.TRANSCRIPTION_CRASHED)
}
