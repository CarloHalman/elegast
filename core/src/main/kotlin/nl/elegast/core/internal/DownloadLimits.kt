package nl.elegast.core.internal

import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Thrown when a download is stopped by [DownloadLimits]. The message is shown as the reason the download failed. */
internal class DownloadRefused(reason: nl.elegast.core.FailureReason, message: String) : FailureException(reason, message)

/**
 * What one download may take: at most [maxBytes] on the storage, and [reserveBytes] free must stay after it. A wrong
 * link to a huge file, or a server that keeps sending, is stopped here and never fills the storage, which would make the
 * next recording refuse to start or cut it short. [freeBytes] is the free space of the storage the file goes to.
 */
internal class DownloadLimits(val maxBytes: Long, val reserveBytes: Long, val freeBytes: () -> Long) {
    /**
     * Refuses a download before its first byte is written. [have] is what is on the storage already, [announced] the
     * bytes the server says are still to come, or 0 when it does not say.
     */
    fun checkAnnounced(have: Long, announced: Long) {
        if (announced > 0 && have + announced > maxBytes) throw DownloadRefused(nl.elegast.core.FailureReason.TOO_LARGE, TOO_LARGE)
        if (freeBytes() - announced.coerceAtLeast(0) < reserveBytes) throw DownloadRefused(nl.elegast.core.FailureReason.NO_SPACE, NO_SPACE)
    }

    /**
     * Copies [input] to [out] and returns the total size, [have] included. The copy stops with [DownloadRefused] before
     * a block that would take the file past [maxBytes] is written, and when the free space falls below the reserve, as
     * it does when a recording writes at the same time. [onProgress] gets the total after each block.
     */
    suspend fun copy(input: InputStream, out: OutputStream, have: Long, onProgress: (Long) -> Unit = {}): Long {
        val context = currentCoroutineContext()
        val buffer = ByteArray(1 shl 16)
        var done = have
        var sinceSpaceCheck = 0L
        while (true) {
            context.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            if (done + n > maxBytes) throw DownloadRefused(nl.elegast.core.FailureReason.TOO_LARGE, TOO_LARGE)
            out.write(buffer, 0, n)
            done += n
            sinceSpaceCheck += n
            if (sinceSpaceCheck >= SPACE_CHECK_BYTES) {
                sinceSpaceCheck = 0
                if (freeBytes() < reserveBytes) throw DownloadRefused(nl.elegast.core.FailureReason.NO_SPACE, NO_SPACE)
            }
            onProgress(done)
        }
        return done
    }

    companion object {
        const val TOO_LARGE = "The download is larger than it should be"
        const val NO_SPACE = "There is not enough free space to go on downloading"
        private const val SPACE_CHECK_BYTES = 8L shl 20
    }
}

/** Opens [url] for a download, with the timeouts of every model download. */
internal fun openDownload(url: String): URLConnection =
    URL(url).openConnection().apply {
        connectTimeout = DOWNLOAD_TIMEOUT_MS
        readTimeout = DOWNLOAD_TIMEOUT_MS
    }

private const val DOWNLOAD_TIMEOUT_MS = 30_000

/** Lets a progress report through at most four times a second, so a fast copy does not flood the state. */
internal class Throttle {
    private var last = 0L

    operator fun invoke(report: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - last > REPORT_MS) {
            last = now
            report()
        }
    }

    private companion object {
        const val REPORT_MS = 250L
    }
}
