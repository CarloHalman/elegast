package nl.elegast.core.internal

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.elegast.core.Elegast
import nl.elegast.core.FailureReason
import nl.elegast.core.ModelState
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * Downloads, unpacks and deletes the transcription models. Each model has its own folder named after its id, so a model
 * can be added or removed without touching another. The model is the only thing the app fetches from the network.
 * One download or unpack runs at a time. [state] follows the active model, [states] every model.
 *
 * An install made before models had ids kept Parakeet in the folder `parakeet-tdt-0.6b-v3-int8`, which is the id of
 * Parakeet now: that install is found as it is and needs no download.
 */
internal class ModelManager(
    private val context: Context,
    private val scope: CoroutineScope,
    initialActiveId: String = Elegast.DEFAULT_MODEL_ID,
    /** The models this manager handles. The first is the fallback for an unknown id. */
    private val specs: List<ModelSpec> = ModelRegistry.all,
    /** What a download of an archive without a known size may take, and what an unpack may write. */
    private val limits: UnpackLimits = UnpackLimits(),
    /** The free space of the storage the models go to. */
    private val freeBytes: () -> Long = { context.noBackupFilesDir.usableSpace },
    /** Hears the id of a model this manager made active by itself, see [activatePresent], so the setting can follow. */
    private val onActivated: (String) -> Unit = {},
) {
    private val root = File(context.noBackupFilesDir, "models")
    private val partFile = File(root, "model-archive.part")

    /** The address [partFile] was downloaded from. */
    private val partUrlFile = File(root, "model-archive.url")

    /** Where an archive is unpacked before it is moved into place. */
    private val staging = File(root, "unpacking")

    init {
        specs.forEach { ModelArchive.restore(dirOf(it.id)) }
        // An unpack the app was stopped in leaves its half model here, up to the size of a whole model. No job runs yet.
        staging.deleteRecursively()
    }

    private val lock = Any()

    /** Guarded by [lock]. */
    private var active = (specs.firstOrNull { it.id == initialActiveId } ?: specs.first()).id

    private val mutableStates = MutableStateFlow(specs.associate { it.id to diskState(it) })

    /** The state of every model of the registry, by id. */
    val states: StateFlow<Map<String, ModelState>> = mutableStates

    private val mutableState = MutableStateFlow(mutableStates.value.getValue(active))

    /** The state of the active model. */
    val state: StateFlow<ModelState> = mutableState

    /**
     * Guarded by [lock]: the newest download, unpack or delete job. Each new job waits until it ended, so the jobs run one
     * at a time and in the order they were asked for, and no two of them use the model files together.
     */
    private var lastWork: Job? = null

    /** Guarded by [lock]. */
    private var job: Job? = null

    /** Guarded by [lock]: the model the running [job] works on. */
    private var busyId: String? = null

    /** Guarded by [lock]. Only the job of the current generation may change the state. */
    private var generation = 0

    /** Guarded by [lock]: the deletes that have not finished, by model id. */
    private val deletesPending = HashMap<String, Int>()

    val activeId: String get() = synchronized(lock) { active }

    /** The description of the active model. */
    val spec: ModelSpec get() = specOf(activeId)

    /** The files of the active model. */
    val files: ModelFiles get() = filesOf(activeId)

    fun dirOf(id: String) = File(root, id)

    /** The description of model [id], or of the first model for an id that is not in the registry. */
    fun specOf(id: String): ModelSpec = specs.firstOrNull { it.id == id } ?: specs.first()

    fun filesOf(id: String) = ModelFiles(dirOf(id), specOf(id))

    /** The ids of the models that are on the phone, complete and ready to read. */
    fun installed(): List<String> = specs.map { it.id }.filter { mutableStates.value[it] is ModelState.Ready }

    /**
     * Makes a model that is on the phone active when the active one is not, and gives its id, or null when nothing
     * changed. [preferred] goes first when it is on the phone, such as the model whose download just finished. A model
     * that is on the phone is never switched away from. So notes are read as soon as any model is there.
     */
    fun activatePresent(preferred: String? = null): String? {
        val picked = synchronized(lock) {
            if (isPresent(active)) return null
            val states = mutableStates.value
            val id = preferred?.takeIf { states[it] is ModelState.Ready } ?: specs.firstOrNull { states[it.id] is ModelState.Ready }?.id ?: return null
            active = id
            mutableState.value = states.getValue(id)
            id
        }
        onActivated(picked)
        return picked
    }

    /** Called with [lock] held: the files of model [id] are complete and no delete of them waits. A download over them leaves them in place until it is done. */
    private fun isPresent(id: String) = (deletesPending[id] ?: 0) == 0 && filesOf(id).isComplete()

    /** Makes [id] the active model. An id that is not in the registry is ignored. */
    fun activate(id: String): Unit = synchronized(lock) {
        if (specs.none { it.id == id }) return
        active = id
        mutableState.value = mutableStates.value.getValue(id)
    }

    fun download(url: String, id: String = activeId) = start(id, ModelState.Downloading(0, 0)) { report ->
        val pin = ModelRegistry.pinFor(url, specs)
        // A pinned archive is exactly its pinned size; any other link may be as large as a model can unpack to.
        val archive = fetch(url, DownloadLimits(pin?.bytes ?: limits.totalBytes, limits.reserveBytes, freeBytes), report)
        try {
            pin?.let { ModelArchive.verify(archive, it) }
            archive.inputStream().use { unpack(id, it, archive.length(), report) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A broken or wrong archive would otherwise be resumed and fail again at every try.
            archive.delete()
            throw e
        }
        archive.delete()
    }

    fun import(archiveUri: String, id: String = activeId) = start(id, ModelState.Unpacking(0, 0)) { report ->
        val uri = Uri.parse(archiveUri)
        val length = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val input = context.contentResolver.openInputStream(uri) ?: throw FailureException(FailureReason.CANNOT_INSTALL, "The archive could not be opened")
        input.use { unpack(id, it, length, report) }
    }

    /** Stops the running download or unpack, whichever model it is for, and puts that model's state back to what is on the storage. */
    fun cancel(): Unit = synchronized(lock) {
        val id = busyId?.takeIf { job?.isActive == true } ?: return
        generation++
        job?.cancel()
        setState(id, diskStateUnlessDeleting(id))
    }

    /** Like [cancel], but only when the running job is for model [id]. */
    fun cancel(id: String): Unit = synchronized(lock) {
        if (busyId == id) cancel()
    }

    /**
     * Stops a download or unpack of this model and deletes it. The state says missing at once, so no new reading loads
     * it. The files go inside [unloaded], which must run them once the loaded model is let go and with the model lock
     * held: a reading that loads files while they disappear can stop the app.
     */
    fun delete(id: String = activeId, unloaded: suspend (deleteFiles: () -> Unit) -> Unit): Unit = synchronized(lock) {
        if (job?.isActive == true && busyId == id) {
            generation++
            job?.cancel()
        }
        deletesPending.merge(id, 1, Int::plus)
        setState(id, ModelState.Missing)
        val before = lastWork
        lastWork = scope.launch(Dispatchers.IO) {
            try {
                waitFor(before)
                unloaded {
                    dirOf(id).deleteRecursively()
                    partFile.delete()
                    partUrlFile.delete()
                }
            } finally {
                synchronized(lock) { deletesPending.merge(id, -1, Int::plus) }
            }
        }
    }

    /** Starts [block] after the jobs before it ended. A tap while a download or unpack runs does nothing. */
    private fun start(id: String, initial: ModelState, block: suspend (report: (ModelState) -> Unit) -> Unit): Unit = synchronized(lock) {
        if (specs.none { it.id == id } || job?.isActive == true) return
        val current = ++generation
        val report = { state: ModelState -> publish(current, id, state) }
        busyId = id
        setState(id, initial)
        val before = lastWork
        job = scope.launch(Dispatchers.IO) {
            waitFor(before)
            try {
                root.mkdirs()
                block(report)
                report(ModelState.Ready(filesOf(id).sizeBytes()))
                if (synchronized(lock) { generation == current }) activatePresent(preferred = id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                report(ModelState.Failed(Failures.rawOf(e), Failures.reasonOf(e)))
            }
        }
        lastWork = job
    }

    /** Waits until [before] ended, also when this job is cancelled meanwhile, so two jobs never overlap. */
    private suspend fun CoroutineScope.waitFor(before: Job?) {
        withContext(NonCancellable) { before?.join() }
        ensureActive()
    }

    private fun publish(jobGeneration: Int, id: String, state: ModelState) = synchronized(lock) {
        if (jobGeneration == generation) setState(id, state)
    }

    /** Called with [lock] held. */
    private fun setState(id: String, state: ModelState) {
        mutableStates.value = mutableStates.value + (id to state)
        if (id == active) mutableState.value = state
    }

    private fun diskState(spec: ModelSpec): ModelState = filesOf(spec.id).let { if (it.isComplete()) ModelState.Ready(it.sizeBytes()) else ModelState.Missing }

    /** Called with [lock] held. */
    private fun diskStateUnlessDeleting(id: String): ModelState =
        if ((deletesPending[id] ?: 0) == 0) diskState(specOf(id)) else ModelState.Missing

    /**
     * Downloads to a partial file and carries on where an earlier attempt stopped, when the server allows it. [downloadLimits]
     * stop a file that is announced or turns out larger than allowed, and one that leaves too little free space for the
     * next recording. Such a download is dropped with its partial file, as a carried on one would meet the limit again.
     */
    private suspend fun fetch(url: String, downloadLimits: DownloadLimits, report: (ModelState) -> Unit): File {
        // A part file of another address would be carried on with the bytes of this one.
        if (partUrlFile.takeIf { it.isFile }?.readText() != url) partFile.delete()
        if (partFile.length() > downloadLimits.maxBytes) partFile.delete()
        partUrlFile.writeText(url)
        var offset = partFile.length()
        val connection = openDownload(url) as HttpURLConnection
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
                    throw FailureException(FailureReason.BAD_DOWNLOAD, "The partial download no longer fits the server file, try again")
                }
                else -> throw FailureException(FailureReason.SERVER_ERROR, "The server answered $code")
            }
            val length = connection.contentLengthLong
            val total = if (length > 0) offset + length else 0L
            downloadLimits.checkAnnounced(offset, length)
            report(ModelState.Downloading(offset, total))
            val throttle = Throttle()
            var done = offset
            connection.inputStream.use { input ->
                java.io.FileOutputStream(partFile, offset > 0).use { out ->
                    done = downloadLimits.copy(input, out, offset) { soFar -> throttle { report(ModelState.Downloading(soFar, total)) } }
                }
            }
            if (total > 0 && done != total) throw FailureException(FailureReason.BAD_DOWNLOAD, "The download ended early at $done of $total bytes")
        } catch (e: DownloadRefused) {
            partFile.delete()
            partUrlFile.delete()
            throw e
        } finally {
            connection.disconnect()
        }
        return partFile
    }

    /** Unpacks a model archive (tar.bz2) next to the model [id] and then puts it in place of the old one. */
    private suspend fun unpack(id: String, archive: InputStream, archiveBytes: Long, report: (ModelState) -> Unit) = withContext(Dispatchers.IO) {
        staging.deleteRecursively()
        staging.mkdirs()
        report(ModelState.Unpacking(0, archiveBytes))
        val throttle = Throttle()
        try {
            ModelArchive.extract(archive.buffered(1 shl 16), staging, freeBytes, limits, names = specOf(id).files) { read ->
                throttle { report(ModelState.Unpacking(read, archiveBytes)) }
            }
            ModelArchive.install(staging, dirOf(id))
        } finally {
            staging.deleteRecursively()
        }
    }

}

/** Counts the bytes read from [input] and tells [onStep] the total about every [step] bytes. */
private class CountingInputStream(input: InputStream, private val step: Long, private val onStep: (Long) -> Unit) : FilterInputStream(input) {
    private var count = 0L
    private var next = step

    override fun read(): Int = super.read().also { if (it >= 0) add(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }

    override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) add(it) }

    private fun add(n: Long) {
        count += n
        if (count >= next) {
            next = count + step
            onStep(count)
        }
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

/**
 * Checks, unpacks and puts in place a model archive. A custom address or an imported file has no known hash, see
 * [ModelRegistry.pinFor]: it is only held to the [UnpackLimits].
 */
internal object ModelArchive {
    /** True when the Content-Range header of a 416 answer gives the size of the server file as [partBytes]. */
    fun isWholeFile(contentRange: String?, partBytes: Long): Boolean =
        partBytes > 0 && contentRange?.trim()?.let { Regex("bytes \\*/(\\d+)").matchEntire(it) }?.groupValues?.get(1)?.toLongOrNull() == partBytes

    /** Refuses a file whose size or SHA-256 differs from [pin]. */
    fun verify(file: File, pin: ArchivePin) {
        if (file.length() != pin.bytes) throw FailureException(FailureReason.BAD_DOWNLOAD, "The download has ${file.length()} bytes instead of ${pin.bytes}")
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
        if (hex != pin.sha256) throw FailureException(FailureReason.BAD_DOWNLOAD, "The download is not the expected model archive")
    }

    /**
     * Writes the files the recogniser needs from a tar.bz2 archive into [staging], under their own name only, so no
     * entry can write outside it. [freeBytes] is the free space on the storage. [onProgress] gets the bytes of the archive
     * read so far, about every 64 KB, also while entries that are not kept are passed over: an archive can hold large
     * files the model does not need before the ones it does.
     */
    suspend fun extract(
        archive: InputStream,
        staging: File,
        freeBytes: () -> Long,
        limits: UnpackLimits = UnpackLimits(),
        names: Set<String> = ModelFiles.REQUIRED_NAMES,
        onProgress: (archiveBytesRead: Long) -> Unit = {},
    ) {
        val context = currentCoroutineContext()
        var total = 0L
        TarArchiveInputStream(BZip2CompressorInputStream(CountingInputStream(archive, PROGRESS_STEP, onProgress), true)).use { tar ->
            while (true) {
                context.ensureActive()
                val entry = tar.nextEntry ?: break
                if (!entry.isFile || entry.isSymbolicLink || entry.isLink) continue
                val name = entry.name.substringAfterLast('/')
                if (name !in names) continue
                if (entry.realSize > limits.entryBytes || total + entry.realSize > limits.totalBytes) throw FailureException(FailureReason.TOO_LARGE, TOO_LARGE)
                if (freeBytes() - entry.realSize < limits.reserveBytes) throw FailureException(FailureReason.NO_SPACE, NO_SPACE)
                var written = 0L
                File(staging, name).outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        context.ensureActive()
                        val n = tar.read(buffer)
                        if (n < 0) break
                        written += n
                        if (written > limits.entryBytes || total + written > limits.totalBytes) throw FailureException(FailureReason.TOO_LARGE, TOO_LARGE)
                        // The size an entry claims is not trusted, and a recording may be writing as well: check as it goes.
                        if (freeBytes() - n < limits.reserveBytes) throw FailureException(FailureReason.NO_SPACE, NO_SPACE)
                        out.write(buffer, 0, n)
                    }
                }
                total += written
            }
        }
        if (!ModelFiles(staging, names).isComplete()) throw FailureException(FailureReason.BAD_DOWNLOAD, "The archive does not hold the expected model files")
    }

    /** Moves [staging] to [target]. The old model is moved aside first and comes back when the move fails. */
    fun install(staging: File, target: File, rename: (File, File) -> Boolean = File::renameTo) {
        val old = oldDir(target)
        old.deleteRecursively()
        if (target.exists() && !rename(target, old)) throw FailureException(FailureReason.CANNOT_INSTALL, "The old model could not be moved aside")
        if (!rename(staging, target)) {
            // When this fails too, [restore] tries again at the next start.
            if (old.exists()) {
                val _ = rename(old, target)
            }
            throw FailureException(FailureReason.CANNOT_INSTALL, "The model could not be moved into place")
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

    private const val PROGRESS_STEP = 64L shl 10
    private const val TOO_LARGE = "The archive unpacks to more than a model can be"
    private const val NO_SPACE = "There is not enough free space to unpack the model"
}
