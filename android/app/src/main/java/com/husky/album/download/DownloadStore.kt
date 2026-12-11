package com.husky.album.download

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.husky.album.data.Api
import com.husky.album.data.Entry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** One download job shown in the downloads sheet. */
data class DownloadTask(
    val id: Long,
    val entry: Entry,
    val status: Status = Status.Queued,
    val transferred: Long = 0,
    val declaredTotal: Long = -1,
    val failureMessage: String? = null,
) {
    sealed interface Status {
        data object Queued : Status
        data object Downloading : Status
        data object Done : Status
        data class Failed(val message: String) : Status
    }

    val fraction: Float?
        get() = if (declaredTotal > 0) (transferred.toFloat() / declaredTotal).coerceIn(0f, 1f) else null
}

/**
 * Application-scoped download queue: fetches selected entries from the server
 * and files them into the device gallery / downloads via MediaStore.
 */
object DownloadStore {

    private lateinit var appContext: Context
    private var nextId = 1L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Two parallel downloads are plenty over the public tunnel. */
    private val slots = Semaphore(2)

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun enqueue(entries: List<Entry>) {
        if (entries.isEmpty()) return
        val created = entries.map { entry ->
            DownloadTask(id = nextId++, entry = entry)
        }
        _tasks.update { current -> current + created }
        created.forEach { task ->
            scope.launch {
                slots.withPermit { process(task) }
            }
        }
    }

    /** Drops finished (done or failed) tasks; keeps queued/running ones. */
    fun clearFinished() {
        _tasks.update { list ->
            list.filterNot { it.status == DownloadTask.Status.Done || it.status is DownloadTask.Status.Failed }
        }
    }

    private suspend fun process(task: DownloadTask) {
        update(task.id) { it.copy(status = DownloadTask.Status.Downloading) }
        val tempDir = File(appContext.cacheDir, "downloads").apply { mkdirs() }
        val temp = File(tempDir, Api.tempFileName(task.entry.name))
        try {
            Api.download(task.entry, temp) { written, total ->
                update(task.id) { it.copy(transferred = written, declaredTotal = total) }
            }
            MediaSaver.save(appContext, temp, task.entry)
            temp.delete()
            update(task.id) { it.copy(status = DownloadTask.Status.Done) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            temp.delete()
            throw cancelled
        } catch (error: Exception) {
            temp.delete()
            update(task.id) {
                it.copy(status = DownloadTask.Status.Failed(error.message ?: "Download failed"))
            }
        }
    }

    private inline fun update(id: Long, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}

/**
 * Files a downloaded temp file into the public media collections.
 * API 29+ uses scoped storage (RELATIVE_PATH + IS_PENDING); API 26-28 writes
 * into the public directory directly and registers it with MediaStore.
 */
object MediaSaver {

    private val imageExtensions = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "tif", "tiff", "heic", "heif", "avif", "svg"
    )
    private val videoExtensions = setOf("mp4", "mov", "m4v", "mkv", "avi", "webm")

    suspend fun save(context: Context, file: File, entry: Entry): Uri =
        withContext(Dispatchers.IO) {
            val extension = entry.name.substringAfterLast('.', "").lowercase()
            val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            when {
                extension in imageExtensions -> saveMedia(
                    context, file, entry,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "Pictures/MyAlbum",
                    mimeType ?: "image/jpeg",
                )

                extension in videoExtensions -> saveMedia(
                    context, file, entry,
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    "Movies/MyAlbum",
                    mimeType ?: "video/mp4",
                )

                else -> saveMedia(
                    context, file, entry,
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "Download/MyAlbum",
                    mimeType ?: "application/octet-stream",
                )
            }
        }

    private fun saveMedia(
        context: Context,
        file: File,
        entry: Entry,
        collection: Uri,
        relativePath: String,
        mimeType: String,
    ): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val displayName = uniqueName(resolver, collection, entry.name, relativePath)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("MediaStore insert failed for ${entry.name}")
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot open MediaStore output for ${entry.name}")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        }

        // API 26-28: direct write into the public directory + MediaStore registration.
        val publicDirName = when (collection) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI -> "Pictures"
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI -> "Movies"
            else -> "Download"
        }
        val dir = Environment.getExternalStoragePublicDirectory(publicDirName).apply { mkdirs() }
        var destination = File(dir, entry.name)
        var counter = 1
        val baseName = entry.name.substringBeforeLast('.', entry.name)
        val extension = entry.name.substringAfterLast('.', "")
        while (destination.exists()) {
            val suffixed = if (extension.isEmpty()) "$baseName ($counter)" else "$baseName ($counter).$extension"
            destination = File(dir, suffixed)
            counter++
        }
        file.copyTo(destination, overwrite = false)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, destination.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.DATA, destination.absolutePath)
        }
        return resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore insert failed for ${entry.name}")
    }

    /** Avoids duplicate gallery entries when the same album is downloaded twice. */
    private fun uniqueName(
        resolver: ContentResolver,
        collection: Uri,
        name: String,
        relativePath: String,
    ): String {
        val baseName = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var candidate = name
        var counter = 1
        while (exists(resolver, collection, candidate, relativePath)) {
            candidate =
                if (extension.isEmpty()) "$baseName ($counter)" else "$baseName ($counter).$extension"
            counter++
        }
        return candidate
    }

    private fun exists(
        resolver: ContentResolver,
        collection: Uri,
        displayName: String,
        relativePath: String,
    ): Boolean {
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND " +
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(displayName, "$relativePath%")
        resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)
            ?.use { cursor -> return cursor.count > 0 }
        return false
    }
}