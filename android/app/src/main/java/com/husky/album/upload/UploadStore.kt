package com.husky.album.upload

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.husky.album.Diag
import com.husky.album.data.Api
import com.husky.album.data.UploadCheckResult
import com.husky.album.data.UploadManifestItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Progress emissions while hashing are throttled to this granularity (bytes). */
private const val HASH_REPORT_INTERVAL = 1024 * 1024L

/** Transfer-speed window and the progress-ticker period for [UploadStore]. */
private const val SPEED_WINDOW_MS = 8_000L
private const val PROGRESS_TICK_MS = 1_000L

/** A file picked from the system picker, ready to upload. */
data class PickedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    /** Capture time in ms when known (DATE_TAKEN, else DATE_MODIFIED), else 0. */
    val lastModifiedMs: Long,
)

data class UploadTask(
    val id: Long,
    val file: PickedFile,
    val targetDir: String,
    val status: Status = Status.Queued,
    val transferred: Long = 0,
    val failureMessage: String? = null,
    /** Server sha256 from the pre-check when the target already exists at the
     *  same size; null means "just upload". */
    val serverHash: String? = null,
) {
    sealed interface Status {
        data object Queued : Status

        /** Hashing the local copy to compare against [UploadTask.serverHash]. */
        data object Verifying : Status
        data object Uploading : Status
        data object Done : Status

        /** Same content already on the server; nothing was transferred. */
        data object Skipped : Status
        data class Failed(val message: String) : Status
    }

    val fraction: Float?
        get() = if (file.size > 0) (transferred.toFloat() / file.size).coerceIn(0f, 1f) else null
}

/** Aggregate queue state for the sheet header: counts, live speed and ETA. */
data class UploadProgress(
    val total: Int,
    val finished: Int,
    val failed: Int,
    val speedBytesPerSec: Double,
    val remainingBytes: Long,
    val etaSeconds: Long?,
)

/**
 * Application-scoped upload queue: streams picked files to the server's
 * single-shot upload channel (spec §6.4) with live progress. Two parallel
 * transfers — the public tunnel is the bottleneck, more threads only contend.
 */
object UploadStore {

    private lateinit var appContext: Context
    private var nextId = 1L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)

    private val _tasks = MutableStateFlow<List<UploadTask>>(emptyList())
    val tasks: StateFlow<List<UploadTask>> = _tasks.asStateFlow()

    private val _completionEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)

    /** Emits whenever a task reaches a terminal state (done or failed), so the
     *  browse grid can refresh and show the newly uploaded files. */
    val completionEvents: SharedFlow<Unit> = _completionEvents.asSharedFlow()

    private val _progress = MutableStateFlow(
        UploadProgress(
            total = 0, finished = 0, failed = 0,
            speedBytesPerSec = 0.0, remainingBytes = 0, etaSeconds = null,
        )
    )

    /** Counts, live transfer speed and ETA for the queue sheet header. */
    val progress: StateFlow<UploadProgress> = _progress.asStateFlow()

    // ---- transfer-speed sampling --------------------------------------
    private class Sample(val atMs: Long, val cumBytes: Long)

    private val speedSamples = ArrayDeque<Sample>()
    private val speedLock = Any()
    private var cumTransferred = 0L
    private val lastWrittenByTask = HashMap<Long, Long>()

    fun init(context: Context) {
        appContext = context.applicationContext
        // 1Hz ticker so header speed/ETA keep moving between progress
        // callbacks and decay to zero once transfers stop.
        scope.launch {
            while (true) {
                delay(PROGRESS_TICK_MS)
                refreshProgress()
            }
        }
    }

    /** Read display name / size / capture time from picked URIs. */
    fun resolve(context: Context, uris: List<Uri>): List<PickedFile> {
        val startedAt = System.nanoTime()
        val files = uris.map { uri -> resolveOne(context, uri) }
        Diag.log(
            "resolve ${files.size} uris in ${(System.nanoTime() - startedAt) / 1_000_000}ms"
        )
        return files
    }

    private fun resolveOne(context: Context, uri: Uri): PickedFile {
        var name: String? = null
        var size = -1L
        var mtimeMs = 0L
        runCatching {
            // One query per URI instead of two: every extra ContentResolver
            // round-trip hurts when the picker returns thousands of items.
            context.contentResolver.query(
                uri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
                    MediaStore.MediaColumns.DATE_TAKEN,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                ),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    if (!cursor.isNull(0)) name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                    val takenIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                    val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (takenIdx >= 0 && !cursor.isNull(takenIdx)) {
                        mtimeMs = cursor.getLong(takenIdx)
                    } else if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        mtimeMs = cursor.getLong(modIdx) * 1000
                    }
                }
            }
        }
        val fallback = uri.lastPathSegment?.substringAfterLast('/')
            ?: "upload_${System.currentTimeMillis()}"
        return PickedFile(uri, name ?: fallback, size, mtimeMs)
    }

    fun enqueue(files: List<PickedFile>, targetDir: String) {
        if (files.isEmpty()) return
        val created = files.map { file ->
            UploadTask(id = nextId++, file = file, targetDir = targetDir)
        }
        _tasks.update { current -> current + created }
        refreshProgress()
        scope.launch {
            // Pre-check first (spec §6.4): identical content is skipped without
            // transferring a byte. Workers start after the verdicts are in.
            val checked = runCheck(created, targetDir)
            val byId = checked.associateBy { it.id }
            _tasks.update { current -> current.map { task -> byId[task.id] ?: task } }
            checked.forEach { task ->
                if (task.status !is UploadTask.Status.Failed) {
                    scope.launch { slots.withPermit { process(task) } }
                }
            }
        }
    }

    /** Manifest chunk size for the pre-check; the server caps a request at 2000. */
    private val checkChunkSize = 500

    /**
     * Asks the server which picked files already exist at the same size; those
     * come back with the server hash for local comparison. A failed check falls
     * back to plain upload — better to resend than to miss (spec §6.4).
     */
    private suspend fun runCheck(
        tasks: List<UploadTask>,
        targetDir: String,
    ): List<UploadTask> {
        val results = ArrayList<UploadCheckResult?>(tasks.size)
        tasks.chunked(checkChunkSize).forEach { chunk ->
            val chunkResults = runCatching {
                Api.uploadCheck(
                    targetDir,
                    chunk.map { task ->
                        UploadManifestItem(
                            rel = task.file.name,
                            size = task.file.size,
                            mtime = task.file.lastModifiedMs / 1000,
                        )
                    },
                )
            }.getOrNull()
            chunk.forEachIndexed { index, _ ->
                results.add(chunkResults?.getOrNull(index))
            }
        }
        return tasks.mapIndexed { index, task ->
            val result = results.getOrNull(index)
            when {
                result == null -> task
                result.state == "verify" -> task.copy(serverHash = result.hash)
                result.state == "error" -> task.copy(
                    status = UploadTask.Status.Failed("无效路径：${result.error}")
                )

                else -> task
            }
        }
    }

    /** Re-queue a failed task; its content URI is still openable. */
    fun retry(id: Long) {
        val task = _tasks.value.firstOrNull {
            it.id == id && it.status is UploadTask.Status.Failed
        } ?: return
        val reset = task.copy(
            status = UploadTask.Status.Queued, transferred = 0, failureMessage = null
        )
        lastWrittenByTask.remove(id)
        _tasks.update { list -> list.map { if (it.id == id) reset else it } }
        refreshProgress()
        scope.launch { slots.withPermit { process(reset) } }
    }

    /** Drops finished (done, skipped or failed) tasks; keeps queued/running ones. */
    fun clearFinished() {
        _tasks.update { list ->
            list.filterNot {
                it.status == UploadTask.Status.Done ||
                    it.status == UploadTask.Status.Skipped ||
                    it.status is UploadTask.Status.Failed
            }
        }
        refreshProgress()
    }

    private suspend fun process(task: UploadTask) {
        try {
            if (task.serverHash != null) {
                // Same-size target exists: hash the local copy and compare
                // (spec §6.4). Equal content is skipped without transferring.
                update(task.id) {
                    it.copy(status = UploadTask.Status.Verifying, transferred = 0)
                }
                val localHash = sha256Of(task.file) { written ->
                    update(task.id) { it.copy(transferred = written) }
                }
                if (localHash == task.serverHash) {
                    update(task.id) {
                        it.copy(status = UploadTask.Status.Skipped, transferred = task.file.size)
                    }
                    return
                }
                // Same size, different bytes: upload; the server suffixes clashes.
            }
            update(task.id) { it.copy(status = UploadTask.Status.Uploading) }
            Api.upload(
                context = appContext,
                uri = task.file.uri,
                name = task.file.name,
                size = task.file.size,
                mtimeMs = task.file.lastModifiedMs,
                targetDir = task.targetDir,
            ) { written ->
                noteTransfer(task.id, written)
                update(task.id) { it.copy(transferred = written) }
            }
            update(task.id) { it.copy(status = UploadTask.Status.Done) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            update(task.id) {
                it.copy(status = UploadTask.Status.Failed(error.message ?: "Upload failed"))
            }
        } finally {
            _completionEvents.tryEmit(Unit)
        }
    }

    /** Streaming SHA-256 of a picked file; progress reported every 1MB. */
    private suspend fun sha256Of(file: PickedFile, onProgress: (Long) -> Unit): String =
        withContext(Dispatchers.IO) {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = appContext.contentResolver.openInputStream(file.uri)
                ?: throw IllegalStateException("Cannot open ${file.name}")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastReported = -HASH_REPORT_INTERVAL
            input.use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    total += read
                    if (total - lastReported >= HASH_REPORT_INTERVAL) {
                        lastReported = total
                        onProgress(total)
                    }
                }
            }
            onProgress(total)
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private inline fun update(id: Long, transform: (UploadTask) -> UploadTask) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
        refreshProgress()
    }

    /** Records network bytes for one in-flight task into the speed window. */
    private fun noteTransfer(taskId: Long, written: Long) {
        val delta = (written - (lastWrittenByTask[taskId] ?: 0L)).coerceAtLeast(0L)
        lastWrittenByTask[taskId] = written
        if (delta == 0L) return
        synchronized(speedLock) {
            val now = SystemClock.elapsedRealtime()
            cumTransferred += delta
            speedSamples.addLast(Sample(now, cumTransferred))
            while (speedSamples.isNotEmpty() &&
                now - speedSamples.first().atMs > SPEED_WINDOW_MS
            ) {
                speedSamples.removeFirst()
            }
        }
    }

    /** Bytes/sec over the rolling [SPEED_WINDOW_MS] window; ~0 when idle. */
    private fun speedBytesPerSec(): Double = synchronized(speedLock) {
        val now = SystemClock.elapsedRealtime()
        while (speedSamples.size > 1 &&
            now - speedSamples.first().atMs > SPEED_WINDOW_MS
        ) {
            speedSamples.removeFirst()
        }
        val first = speedSamples.firstOrNull() ?: return@synchronized 0.0
        val last = speedSamples.last()
        val spanMs = last.atMs - first.atMs
        if (spanMs < 200L) return@synchronized 0.0
        (last.cumBytes - first.cumBytes) * 1000.0 / spanMs
    }

    private fun refreshProgress() {
        val tasks = _tasks.value
        var finished = 0
        var failed = 0
        var remaining = 0L
        for (task in tasks) {
            when (task.status) {
                UploadTask.Status.Done, UploadTask.Status.Skipped -> finished++
                is UploadTask.Status.Failed -> failed++
                else -> remaining += task.file.size.coerceAtLeast(0L)
            }
        }
        val speed = speedBytesPerSec()
        _progress.value = UploadProgress(
            total = tasks.size,
            finished = finished,
            failed = failed,
            speedBytesPerSec = speed,
            remainingBytes = remaining,
            etaSeconds = if (speed > 1.0 && remaining > 0) (remaining / speed).toLong() else null,
        )
    }
}