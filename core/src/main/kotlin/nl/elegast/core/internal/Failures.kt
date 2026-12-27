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

    /** The reason inside [stored], [FailureReason.UNKNOWN] when it has none (an older build), null when there is no error. */
    fun reasonOfStored(stored: String?): FailureReason? {
        if (stored == null) return null
        return coded(stored)?.first ?: FailureReason.UNKNOWN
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
}
