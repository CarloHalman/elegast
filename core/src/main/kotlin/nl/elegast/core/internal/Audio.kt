package nl.elegast.core.internal

import android.util.Log
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Process
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

internal object AudioConfig {
    const val SAMPLE_RATE = 16_000
    const val OPUS_BITRATE = 24_000

    /** The microphone sources to try, in order. */
    val SOURCES = intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
}

/**
 * Records the microphone as 16 kHz mono 16 bit PCM into a file, on its own thread. [onFailure] runs on that thread when
 * the microphone or the file fails before [stop]. [onBlock] sees every block on that thread once it is in the file.
 * With [maxSamples] the recorder stops writing and lets go of the microphone once that many samples are in the file;
 * [stop] then only closes it.
 */
internal class PcmRecorder(
    private val file: File,
    private val onFailure: () -> Unit = {},
    private val onBlock: ((ShortArray, Int) -> Unit)? = null,
    private val maxSamples: Long = Long.MAX_VALUE,
) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile
    private var recording = false

    @Volatile
    var samplesWritten = 0L
        private set

    @Volatile
    var failure: Throwable? = null
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        val minBuffer = AudioRecord.getMinBufferSize(AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "The microphone does not support 16 kHz mono" }
        // The microphone fills this buffer while a write to the file stalls: a stall shorter than it costs no audio.
        // A phone that refuses the large buffer still records with a small one.
        val audioRecord = openFirst(listOf(maxOf(minBuffer, BUFFER_BYTES), maxOf(minBuffer, AudioConfig.SAMPLE_RATE * 2)))
        audioRecord.startRecording()
        check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "The microphone is in use by another app" }
        record = audioRecord
        recording = true
        thread = Thread({ readLoop(audioRecord) }, "pcm-recorder").also { it.start() }
    }

    /**
     * Opens the first source and buffer size that works. The voice recognition source comes first: the Android
     * compatibility rules give it a flat response without automatic gain or noise reduction. A phone without it records
     * from the plain microphone source.
     */
    @SuppressLint("MissingPermission")
    private fun openFirst(bufferSizes: List<Int>): AudioRecord {
        for (source in AudioConfig.SOURCES) {
            for (bytes in bufferSizes) {
                val candidate = try {
                    AudioRecord(source, AudioConfig.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bytes)
                } catch (e: IllegalArgumentException) {
                    Log.d(LOG_TAG, "Source $source with $bytes bytes was refused: the next one is tried.", e)
                    continue
                }
                if (candidate.state == AudioRecord.STATE_INITIALIZED) return candidate
                candidate.release()
            }
        }
        throw IllegalStateException("The microphone could not be opened")
    }

    private fun readLoop(audioRecord: AudioRecord) {
        // The live transcript reads speech on the other cores while this thread records: it must always come first.
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (e: RuntimeException) {
            Log.d(LOG_TAG, "Some devices refuse the audio priority: the recording then runs at normal priority.", e)
        }
        // A block of 50 ms gives the sound level about 20 times a second.
        val shorts = ShortArray(AudioConfig.SAMPLE_RATE / 20)
        try {
            PcmSink(file).use { sink ->
                val writer = BlockWriter(sink, onBlock)
                while (recording && samplesWritten < maxSamples) {
                    val n = audioRecord.read(shorts, 0, shorts.size)
                    if (n < 0) throw IllegalStateException("The microphone stopped with error $n")
                    writer.write(shorts, n)
                    samplesWritten += n
                }
                // A full clip lets go of the microphone at once, whether or not anyone calls stop.
                if (recording) {
                    try {
                        audioRecord.stop()
                    } catch (e: IllegalStateException) {
                        Log.d(LOG_TAG, "The microphone was stopped already: stop below still releases it.", e)
                    }
                }
            }
        } catch (e: Throwable) {
            failure = e
            if (recording) onFailure()
        }
    }

    /** Stops the microphone and returns the number of samples that were written. */
    fun stop(): Long {
        recording = false
        thread?.join()
        record?.let {
            try {
                it.stop()
            } catch (e: IllegalStateException) {
                Log.d(LOG_TAG, "The recorder was never started or is stopped already: release below still runs.", e)
            }
            it.release()
        }
        record = null
        return samplesWritten
    }

    private companion object {
        /** Eight seconds of 16 kHz mono 16 bit audio. */
        const val BUFFER_BYTES = 8 * AudioConfig.SAMPLE_RATE * 2
    }
}

/**
 * Puts each recorded block in the file first and only then shows it to [listener]. A listener that throws is dropped
 * and the recording goes on: the file never depends on it.
 */
internal class BlockWriter(private val sink: PcmSink, private var listener: ((ShortArray, Int) -> Unit)?) {
    private var bytes = ByteBuffer.allocate(0)

    fun write(samples: ShortArray, n: Int) {
        if (bytes.capacity() < n * 2) bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.clear()
        bytes.asShortBuffer().put(samples, 0, n)
        sink.write(bytes.array(), n * 2)
        val current = listener ?: return
        try {
            current(samples, n)
        } catch (_: Throwable) {
            listener = null
        }
    }
}

/** How loud a block is, for the waveform. */
internal object SoundLevel {
    /** Quieter than this many decibels below full scale counts as silence. */
    private const val FLOOR_DB = 60f

    /** The RMS of the first [n] samples on a decibel scale: 0 for silence or [FLOOR_DB] below full scale, 1 at full scale. */
    fun of(samples: ShortArray, n: Int): Float {
        if (n <= 0) return 0f
        var sum = 0.0
        for (i in 0 until n) {
            val s = samples[i] / 32768.0
            sum += s * s
        }
        val rms = sqrt(sum / n)
        if (rms <= 0.0) return 0f
        return ((20 * log10(rms).toFloat() + FLOOR_DB) / FLOOR_DB).coerceIn(0f, 1f)
    }
}

/**
 * Writes the recorded PCM blocks to the file. Each block goes to the system at once, so a killed app loses at most the
 * block it was reading. About every 5 seconds a sync puts the audio on the storage, so a power loss costs at most that.
 * The sync runs on [syncThread]: a slow storage holds up neither the recording thread nor the microphone. A failed sync
 * fails the next write, so the recording stops as it does when a write fails.
 */
internal class PcmSink(
    file: File,
    private val syncEveryBytes: Long = SYNC_EVERY_BYTES,
    private val sync: (FileOutputStream) -> Unit = { it.fd.sync() },
    private val syncThread: Executor = SYNC_THREAD,
) : Closeable {
    private val out = FileOutputStream(file)
    private var unsynced = 0L
    private val syncWaiting = AtomicBoolean(false)

    /** Guarded by [out], so no sync runs on a closed file. */
    private var closed = false

    @Volatile
    private var syncFailure: Throwable? = null

    fun write(bytes: ByteArray, length: Int) {
        syncFailure?.let { throw IOException("The recording could not be synced to the storage", it) }
        out.write(bytes, 0, length)
        unsynced += length
        if (unsynced >= syncEveryBytes) {
            unsynced = 0
            // At most one sync waits, so a slow storage does not pile them up.
            if (syncWaiting.compareAndSet(false, true)) syncThread.execute(::syncNow)
        }
    }

    private fun syncNow() {
        try {
            synchronized(out) { if (!closed) sync(out) }
        } catch (e: Throwable) {
            syncFailure = e
        } finally {
            syncWaiting.set(false)
        }
    }

    override fun close() = synchronized(out) {
        closed = true
        out.use(sync)
    }

    companion object {
        /** Five seconds of 16 kHz mono 16 bit audio. */
        const val SYNC_EVERY_BYTES = 5L * AudioConfig.SAMPLE_RATE * 2

        private val SYNC_THREAD: Executor = Executors.newSingleThreadExecutor { Thread(it, "pcm-sync").apply { isDaemon = true } }
    }
}

internal object AudioFiles {
    /** Reads a 16 bit little endian PCM file as floats between -1 and 1, in blocks. Inline, so [onBlock] may suspend. */
    inline fun readFloats(file: File, blockSamples: Int, onBlock: (FloatArray, Int) -> Unit) {
        val bytes = ByteArray(blockSamples * 2)
        val floats = FloatArray(blockSamples)
        FileInputStream(file).buffered(1 shl 16).use { input ->
            while (true) {
                var filled = 0
                while (filled < bytes.size) {
                    val n = input.read(bytes, filled, bytes.size - filled)
                    if (n < 0) break
                    filled += n
                }
                val samples = filled / 2
                if (samples == 0) break
                for (i in 0 until samples) {
                    val value = (bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)
                    floats[i] = value.toShort() / 32768f
                }
                onBlock(floats, samples)
                if (filled < bytes.size) break
            }
        }
    }

    /** Wraps a PCM file in a WAV header. Used when the Opus encoder is not available. */
    fun writeWav(pcm: File, wav: File) {
        val dataBytes = pcm.length()
        val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt((36 + dataBytes).toInt()).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        header.putInt(AudioConfig.SAMPLE_RATE).putInt(AudioConfig.SAMPLE_RATE * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(dataBytes.toInt())
        wav.outputStream().use { out ->
            out.write(header.array())
            pcm.inputStream().use { it.copyTo(out) }
        }
    }

    fun durationMs(samples: Long): Long = samples * 1000 / AudioConfig.SAMPLE_RATE

    /** Turns a kept audio file (Opus in Ogg, or WAV) back into a 16 kHz mono PCM file. */
    fun toPcm(audio: File, pcm: File) {
        if (audio.extension.equals("wav", ignoreCase = true)) {
            audio.inputStream().use { input ->
                input.skip(WAV_HEADER_BYTES.toLong())
                pcm.outputStream().use { input.copyTo(it) }
            }
        } else {
            OpusDecoder.decode(audio, pcm)
        }
    }

    const val WAV_HEADER_BYTES = 44
}

/** How long the system codec calls wait for a buffer, in microseconds. */
private const val CODEC_TIMEOUT_US = 10_000L

/** Compresses PCM to Opus in an Ogg file with the system encoder. */
internal object OpusEncoder {
    fun encode(pcm: File, target: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, AudioConfig.SAMPLE_RATE, 1)
        format.setInteger(MediaFormat.KEY_BIT_RATE, AudioConfig.OPUS_BITRATE)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var inputDone = false
            var outputDone = false
            var samplesFed = 0L
            RandomAccessFile(pcm, "r").use { input ->
                val chunk = ByteArray(8192)
                while (!outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (index >= 0) {
                            val buffer = codec.getInputBuffer(index)!!
                            val n = input.read(chunk, 0, minOf(chunk.size, buffer.capacity()))
                            val ptsUs = samplesFed * 1_000_000L / AudioConfig.SAMPLE_RATE
                            if (n <= 0) {
                                codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buffer.clear()
                                buffer.put(chunk, 0, n)
                                codec.queueInputBuffer(index, 0, n, ptsUs, 0)
                                samplesFed += n / 2
                            }
                        }
                    }
                    when (val out = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (out >= 0) {
                            val buffer = codec.getOutputBuffer(out)!!
                            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (!isConfig && info.size > 0 && muxerStarted) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(track, buffer, info)
                            }
                            codec.releaseOutputBuffer(out, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            }
            if (!muxerStarted) throw IOException("The Opus encoder gave no audio")
            // Finishing the file can fail, and then the file is not complete: that must reach the caller.
            muxerStarted = false
            muxer.stop()
        } finally {
            try {
                codec.stop()
            } catch (e: IllegalStateException) {
                Log.d(LOG_TAG, "The codec is stopped already or broke: release below still runs, and a muxer error above still reaches the caller.", e)
            }
            codec.release()
            if (muxer != null) {
                try {
                    if (muxerStarted) muxer.stop()
                } catch (e: IllegalStateException) {
                    Log.d(LOG_TAG, "The muxer error that matters was thrown above; here the file is only closed.", e)
                }
                muxer.release()
            }
        }
    }
}

/** Turns an Opus file back into 16 kHz mono 16 bit PCM with the system decoder. */
internal object OpusDecoder {
    fun decode(source: File, target: File) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("The audio file has no sound track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var rate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, AudioConfig.SAMPLE_RATE)
            var channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var float = false
            var resampler = LinearResampler(rate, AudioConfig.SAMPLE_RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            BufferedOutputStream(target.outputStream(), 1 shl 16).use { out ->
                while (!outputDone) {
                    if (!inputDone) {
                        val index = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (index >= 0) {
                            val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    when (val index = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val changed = decoder.outputFormat
                            rate = changed.intOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                            channels = changed.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            float = changed.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
                            resampler = LinearResampler(rate, AudioConfig.SAMPLE_RATE)
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (index >= 0) {
                            val buffer = decoder.getOutputBuffer(index)!!
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val samples = readSamples(buffer, float)
                            val pcm = resampler.process(mixToMono(samples, samples.size, channels))
                            writeShorts(out, pcm)
                            decoder.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            }
        } finally {
            try {
                codec?.stop()
            } catch (e: IllegalStateException) {
                Log.d(LOG_TAG, "The codec is stopped already or broke: release below still runs.", e)
            }
            codec?.release()
            extractor.release()
        }
    }

    private fun MediaFormat.intOr(key: String, fallback: Int) = if (containsKey(key)) getInteger(key) else fallback

    private fun readSamples(buffer: ByteBuffer, float: Boolean): ShortArray {
        val ordered = buffer.order(ByteOrder.nativeOrder())
        return if (float) {
            val floats = ordered.asFloatBuffer()
            ShortArray(floats.remaining()) { (floats.get().coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        } else {
            val shorts = ordered.asShortBuffer()
            ShortArray(shorts.remaining()).also { shorts.get(it) }
        }
    }

    private fun writeShorts(out: BufferedOutputStream, samples: ShortArray) {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(samples)
        out.write(bytes.array())
    }
}
