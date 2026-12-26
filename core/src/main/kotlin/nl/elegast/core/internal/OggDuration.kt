package nl.elegast.core.internal

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The playing time of an Opus file in an Ogg container, read from the file itself and without decoding it: the
 * position of the last page tells how many samples the file holds. A file that was cut off, or whose last page is not
 * whole, gives null or a shorter time, so a half written encode can be told from a complete one.
 */
internal object OggDuration {
    private const val MAX_PAGE_BYTES = 27 + 255 + 255 * 255
    private const val HEADER_BYTES = 27
    private const val OPUS_RATE = 48_000L
    private val CAPTURE = "OggS".toByteArray()
    private val OPUS_HEAD = "OpusHead".toByteArray()

    /** The playing time in milliseconds, or null when [file] is not a whole Ogg Opus file. */
    fun millis(file: File): Long? {
        val preSkip = preSkip(file) ?: return null
        val granule = lastGranule(file) ?: return null
        return maxOf(0L, granule - preSkip) * 1000 / OPUS_RATE
    }

    /** The samples at the start of the stream that are no sound, from the OpusHead packet in the first page. */
    private fun preSkip(file: File): Long? {
        val head = ByteArray(HEADER_BYTES + 255 + OPUS_HEAD.size + 4)
        val read = RandomAccessFile(file, "r").use { it.read(head) }
        if (read < HEADER_BYTES || !head.startsWith(CAPTURE, 0)) return null
        val at = HEADER_BYTES + (head[26].toInt() and 0xFF)
        if (at + OPUS_HEAD.size + 4 > read || !head.startsWith(OPUS_HEAD, at)) return null
        return ByteBuffer.wrap(head, at + 10, 2).order(ByteOrder.LITTLE_ENDIAN).short.toLong() and 0xFFFF
    }

    /** The position of the last page that ends exactly at the end of the file, or null when there is none. */
    private fun lastGranule(file: File): Long? {
        val length = file.length()
        val size = minOf(length, MAX_PAGE_BYTES.toLong()).toInt()
        val tail = ByteArray(size)
        RandomAccessFile(file, "r").use {
            it.seek(length - size)
            it.readFully(tail)
        }
        for (start in size - HEADER_BYTES downTo 0) {
            if (!tail.startsWith(CAPTURE, start) || tail[start + 4].toInt() != 0) continue
            val segments = tail[start + 26].toInt() and 0xFF
            if (start + HEADER_BYTES + segments > size) continue
            var body = 0
            for (i in 0 until segments) body += tail[start + HEADER_BYTES + i].toInt() and 0xFF
            if (start + HEADER_BYTES + segments + body != size) continue
            val granule = ByteBuffer.wrap(tail, start + 6, 8).order(ByteOrder.LITTLE_ENDIAN).long
            // A page where no packet ends has the position -1: it says nothing about the length.
            return granule.takeIf { it >= 0 }
        }
        return null
    }

    private fun ByteArray.startsWith(prefix: ByteArray, at: Int): Boolean =
        at >= 0 && at + prefix.size <= size && prefix.indices.all { this[at + it] == prefix[it] }
}
