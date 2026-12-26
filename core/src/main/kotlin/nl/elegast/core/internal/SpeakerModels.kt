package nl.elegast.core.internal

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.elegast.core.ModelState

/**
 * Downloads the speaker models of [SpeakerModelRegistry] into [dir] and says whether they are there. Each file is
 * checked against its pinned size and hash before it is used, and the folder only appears once both are complete, so a
 * stopped download leaves no half model behind. A download starts again from the first byte: the files are small.
 */
internal class SpeakerModels(
    private val dir: File,
    private val scope: CoroutineScope,
    private val files: List<SpeakerFileSpec> = SpeakerModelRegistry.all,
    private val freeBytes: () -> Long = { dir.parentFile?.usableSpace ?: Long.MAX_VALUE },
) {
    private val lock = Any()
    private val staging = File(dir.path + ".staging")
    private val part = File(dir.path + ".part")

    /** Guarded by [lock]. */
    private var job: Job? = null

    private val mutableState = MutableStateFlow(diskState())

    val state: StateFlow<ModelState> = mutableState

    /** True while a download runs. */
    val busy: Boolean get() = state.value.let { it is ModelState.Downloading || it is ModelState.Unpacking }

    init {
        staging.deleteRecursively()
        part.delete()
    }

    fun file(spec: SpeakerFileSpec): File = File(dir, spec.fileName)

    private fun diskState(): ModelState =
        if (files.all { file(it).let { f -> f.isFile && f.length() > 0 } }) ModelState.Ready(files.sumOf { file(it).length() }) else ModelState.Missing

    /** Starts the download unless the models are there or it already runs. */
    fun download(): Unit = synchronized(lock) {
        if (job?.isActive == true || mutableState.value is ModelState.Ready) return
        mutableState.value = ModelState.Downloading(0, total())
        job = scope.launch(Dispatchers.IO) {
            var result: ModelState
            try {
                fetchAll()
                result = diskState().takeIf { it is ModelState.Ready } ?: ModelState.Failed("The speaker models are incomplete")
            } catch (e: kotlinx.coroutines.CancellationException) {
                cleanUp()
                mutableState.value = diskState()
                throw e
            } catch (e: Throwable) {
                result = ModelState.Failed(e.message ?: e.javaClass.simpleName)
            }
            // The leftovers go before the state says the download is over.
            cleanUp()
            mutableState.value = result
        }
    }

    private fun cleanUp() {
        staging.deleteRecursively()
        part.delete()
    }

    /** Stops a running download. */
    fun cancel(): Unit = synchronized(lock) { job?.cancel() }

    private fun total() = files.sumOf { it.bytes }

    private suspend fun fetchAll() {
        staging.deleteRecursively()
        staging.mkdirs()
        var done = 0L
        for (spec in files) {
            val target = File(staging, spec.fileName)
            if (spec.inArchive == null) {
                requireSpace(spec.bytes)
                fetch(spec.url, target, done)
                ModelArchive.verify(target, ArchivePin(spec.bytes, spec.sha256))
            } else {
                requireSpace(spec.bytes)
                fetch(spec.url, part, done)
                ModelArchive.verify(part, ArchivePin(spec.bytes, spec.sha256))
                mutableState.value = ModelState.Unpacking(done + spec.bytes, total())
                unpack(spec, target)
                part.delete()
            }
            done += spec.bytes
        }
        ModelArchive.install(staging, dir)
    }

    private fun requireSpace(bytes: Long) {
        if (freeBytes() - bytes < UnpackLimits().reserveBytes) throw IOException("There is not enough free space for the speaker models")
    }

    /** Takes the one file the models need out of the archive in [part], under the name of [spec]. */
    private suspend fun unpack(spec: SpeakerFileSpec, target: File) {
        val unpacked = File(staging, "unpacked")
        unpacked.mkdirs()
        part.inputStream().buffered(1 shl 16).use { input ->
            ModelArchive.extract(input, unpacked, freeBytes, names = setOf(spec.inArchive!!))
        }
        if (!File(unpacked, spec.inArchive).renameTo(target)) throw IOException("The segmentation model could not be moved into place")
        unpacked.deleteRecursively()
    }

    /** Writes [address] to [target], reporting the progress of the whole download that began at [before] bytes. */
    private suspend fun fetch(address: String, target: File, before: Long) {
        val context = currentCoroutineContext()
        val connection = URL(address).openConnection()
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            (connection as? HttpURLConnection)?.let { if (it.responseCode != HttpURLConnection.HTTP_OK) throw IOException("The server answered ${it.responseCode}") }
            var done = before
            var lastReport = 0L
            connection.getInputStream().use { input ->
                target.outputStream().use { out ->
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
                            mutableState.value = ModelState.Downloading(done, total())
                        }
                    }
                }
            }
        } finally {
            (connection as? HttpURLConnection)?.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val REPORT_MS = 250L
    }
}
