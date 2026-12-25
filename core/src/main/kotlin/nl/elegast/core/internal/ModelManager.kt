package nl.elegast.core.internal

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.elegast.core.Elegast
import nl.elegast.core.ModelState
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Downloads, unpacks and deletes the transcription model. The model is the only thing the app fetches from the network. */
internal class ModelManager(private val context: Context, private val scope: CoroutineScope) {
    private val root = File(context.noBackupFilesDir, "models")
    val files = ModelFiles(File(root, "parakeet-tdt-0.6b-v3-int8"))
    private val partFile = File(root, "model-archive.part")

    /** The address [partFile] was downloaded from. */
    private val partUrlFile = File(root, "model-archive.url")

    init {
        ModelArchive.restore(files.dir)
    }

    private val mutableState = MutableStateFlow<ModelState>(if (files.isComplete()) ModelState.Ready(files.sizeBytes()) else ModelState.Missing)
    val state: StateFlow<ModelState> = mutableState

    private val lock = Any()

    /** Runs the download, unpack and delete jobs one at a time, so no two of them use the model files together. */
    private val work = Mutex()

    /** Guarded by [lock]. */
    private var job: Job? = null

    /** Guarded by [lock]. Only the job of the current generation may change the state. */
    private var generation = 0

    /** Guarded by [lock]. */
    private var deletesPending = 0

    fun download(url: String) = start(ModelState.Downloading(0, 0)) { report ->
        val archive = fetch(url, report)
        try {
            ModelArchive.PINS[url]?.let { ModelArchive.verify(archive, it) }
            archive.inputStream().use { unpack(it, archive.length(), report) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A broken or wrong archive would otherwise be resumed and fail again at every try.
            archive.delete()
            throw e
        }
        archive.delete()
    }

    fun import(archiveUri: String) = start(ModelState.Unpacking(0, 0)) { report ->
        val uri = Uri.parse(archiveUri)
        val length = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("The archive could not be opened")
        input.use { unpack(it, length, report) }
    }

    fun cancel(): Unit = synchronized(lock) {
        generation++
        job?.cancel()
        mutableState.value = if (deletesPending == 0 && files.isComplete()) ModelState.Ready(files.sizeBytes()) else ModelState.Missing
    }

    /**
     * Stops a download or unpack and deletes the model. The state says missing at once, so no new reading loads it. The
     * files go inside [unloaded], which must run them once the loaded model is let go and with the model lock held: a
     * reading that loads files while they disappear can stop the app.
     */
    fun delete(unloaded: suspend (deleteFiles: () -> Unit) -> Unit): Unit = synchronized(lock) {
        generation++
        job?.cancel()
        deletesPending++
        mutableState.value = ModelState.Missing
        scope.launch(Dispatchers.IO) {
            try {
                work.withLock {
                    unloaded {
                        files.dir.deleteRecursively()
                        partFile.delete()
                        partUrlFile.delete()
                    }
                }
            } finally {
                synchronized(lock) { deletesPending-- }
            }
        }
    }

    /** Starts [block] after the jobs before it ended. A tap while a download or unpack runs does nothing. */
    private fun start(initial: ModelState, block: suspend (report: (ModelState) -> Unit) -> Unit): Unit = synchronized(lock) {
        if (job?.isActive == true) return
        val current = ++generation
        val report = { state: ModelState -> publish(current, state) }
        mutableState.value = initial
        job = scope.launch(Dispatchers.IO) {
            work.withLock {
                try {
                    root.mkdirs()
                    block(report)
                    report(ModelState.Ready(files.sizeBytes()))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    report(ModelState.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun publish(jobGeneration: Int, state: ModelState) = synchronized(lock) {
        if (jobGeneration == generation) mutableState.value = state
    }

    /** Downloads to a partial file and carries on where an earlier attempt stopped, when the server allows it. */
    private suspend fun fetch(url: String, report: (ModelState) -> Unit): File {
        val context = currentCoroutineContext()
        // A part file of another address would be carried on with the bytes of this one.
        if (partUrlFile.takeIf { it.isFile }?.readText() != url) partFile.delete()
        partUrlFile.writeText(url)
        var offset = partFile.length()
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
        try {
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> offset = 0
                HttpURLConnection.HTTP_PARTIAL -> Unit
                416 -> {
                    // A process stopped after the last byte and before the unpack left the whole file.
                    if (ModelArchive.isWholeFile(connection.getHeaderField("Content-Range"), offset)) return partFile
                    partFile.delete()
                    throw IOException("The partial download no longer fits the server file, try again")
                }
                else -> throw IOException("The server answered $code")
            }
            val length = connection.contentLengthLong
            val total = if (length > 0) offset + length else 0L
            var done = offset
            report(ModelState.Downloading(done, total))
            var lastReport = 0L
            connection.inputStream.use { input ->
                java.io.FileOutputStream(partFile, offset > 0).use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        context.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > REPORT_MS) {
                            lastReport = now
                            report(ModelState.Downloading(done, total))
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("The download ended early at $done of $total bytes")
        } finally {
            connection.disconnect()
        }
        return partFile
    }

    /** Unpacks a model archive (tar.bz2) next to the model and then puts it in place of the old one. */
    private suspend fun unpack(archive: InputStream, archiveBytes: Long, report: (ModelState) -> Unit) = withContext(Dispatchers.IO) {
        val counting = CountingInputStream(archive.buffered(1 shl 16))
        val staging = File(root, "unpacking")
        staging.deleteRecursively()
        staging.mkdirs()
        report(ModelState.Unpacking(0, archiveBytes))
        var lastReport = 0L
        try {
            ModelArchive.extract(counting, staging, { root.usableSpace }) {
                val now = System.currentTimeMillis()
                if (now - lastReport > REPORT_MS) {
                    lastReport = now
                    report(ModelState.Unpacking(counting.count, archiveBytes))
                }
            }
            ModelArchive.install(staging, files.dir)
        } finally {
            staging.deleteRecursively()
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L
            private set

        override fun read(): Int = super.read().also { if (it >= 0) count++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val REPORT_MS = 250L
    }
}

/** The known size and SHA-256 of a model archive, checked before it is unpacked. */
internal class ArchivePin(val bytes: Long, val sha256: String)

/**
 * How much an archive may unpack. Twice the real model is plenty; the limits and the free space that must stay keep a
 * hostile archive from filling the storage, which would cut the next recording short.
 */
internal class UnpackLimits(
    val entryBytes: Long = 1L shl 30,
    val totalBytes: Long = 3L shl 29,
    val reserveBytes: Long = 256L shl 20,
)

/** Checks, unpacks and puts in place a model archive. */
internal object ModelArchive {
    /** A custom address or an imported file has no known hash: it is only held to the [UnpackLimits]. */
    val PINS = mapOf(
        Elegast.DEFAULT_MODEL_URL to ArchivePin(488_140_948, "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d"),
    )

    /** True when the Content-Range header of a 416 answer gives the size of the server file as [partBytes]. */
    fun isWholeFile(contentRange: String?, partBytes: Long): Boolean =
        partBytes > 0 && contentRange?.trim()?.let { Regex("bytes \\*/(\\d+)").matchEntire(it) }?.groupValues?.get(1)?.toLongOrNull() == partBytes

    /** Refuses a file whose size or SHA-256 differs from [pin]. */
    fun verify(file: File, pin: ArchivePin) {
        if (file.length() != pin.bytes) throw IOException("The download has ${file.length()} bytes instead of ${pin.bytes}")
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (hex != pin.sha256) throw IOException("The download is not the expected model archive")
    }

    /**
     * Writes the files the recogniser needs from a tar.bz2 archive into [staging], under their own name only, so no
     * entry can write outside it. [freeBytes] is the free space on the storage.
     */
    suspend fun extract(archive: InputStream, staging: File, freeBytes: () -> Long, limits: UnpackLimits = UnpackLimits(), onProgress: () -> Unit = {}) {
        val context = currentCoroutineContext()
        var total = 0L
        TarArchiveInputStream(BZip2CompressorInputStream(archive, true)).use { tar ->
            while (true) {
                context.ensureActive()
                val entry = tar.nextEntry ?: break
                if (!entry.isFile || entry.isSymbolicLink || entry.isLink) continue
                val name = entry.name.substringAfterLast('/')
                if (name !in ModelFiles.REQUIRED_NAMES) continue
                if (entry.realSize > limits.entryBytes || total + entry.realSize > limits.totalBytes) throw IOException(TOO_LARGE)
                if (freeBytes() - entry.realSize < limits.reserveBytes) throw IOException("There is not enough free space to unpack the model")
                var written = 0L
                File(staging, name).outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        context.ensureActive()
                        val n = tar.read(buffer)
                        if (n < 0) break
                        written += n
                        if (written > limits.entryBytes || total + written > limits.totalBytes) throw IOException(TOO_LARGE)
                        out.write(buffer, 0, n)
                        onProgress()
                    }
                }
                total += written
            }
        }
        if (!ModelFiles(staging).isComplete()) throw IOException("The archive does not hold the expected model files")
    }

    /** Moves [staging] to [target]. The old model is moved aside first and comes back when the move fails. */
    fun install(staging: File, target: File, rename: (File, File) -> Boolean = File::renameTo) {
        val old = oldDir(target)
        old.deleteRecursively()
        if (target.exists() && !rename(target, old)) throw IOException("The old model could not be moved aside")
        if (!rename(staging, target)) {
            // When this fails too, [restore] tries again at the next start.
            if (old.exists()) {
                val _ = rename(old, target)
            }
            throw IOException("The model could not be moved into place")
        }
        old.deleteRecursively()
    }

    /** Puts the old model back when the app stopped between the two moves of [install]. */
    fun restore(target: File) {
        val old = oldDir(target)
        if (!old.exists()) return
        if (!ModelFiles(target).isComplete() && ModelFiles(old).isComplete()) {
            target.deleteRecursively()
            old.renameTo(target)
        } else {
            old.deleteRecursively()
        }
    }

    private fun oldDir(target: File) = File(target.path + ".old")

    private const val TOO_LARGE = "The archive unpacks to more than a model can be"
}
