package com.husky.album.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Thin client over the my_album HTTP API (spec §7). All calls are suspend and
 * run on [Dispatchers.IO]; failures surface as [ApiException] / [UnauthorizedException].
 */
object Api {

    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    // ------------------------------------------------------------------ auth

    /** username + plaintext password -> proof login; stores csrf token on success. */
    suspend fun login(username: String, password: String): LoginResult {
        val payload = """{"username":${jsonString(username)},"password":${jsonString(Proof.of(username, password))}}"""
        val element = call(
            Request.Builder()
                .url(apiUrl("login"))
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
        )
        val result = json.decodeFromJsonElement(LoginResult.serializer(), element)
        if (result.csrf.isNotEmpty()) Prefs.csrfToken = result.csrf
        Prefs.username = username
        return result
    }

    suspend fun logout() {
        runCatching {
            call(Request.Builder().url(apiUrl("logout")).post(EMPTY_BODY).build())
        }
    }

    /** Session probe on app start; throws on 401 / network errors. */
    suspend fun me(): MeResult {
        val element = call(Request.Builder().url(apiUrl("me")).get().build())
        val result = json.decodeFromJsonElement(MeResult.serializer(), element)
        if (result.csrf.isNotEmpty()) Prefs.csrfToken = result.csrf
        return result
    }

    /** Both parameters are plaintext passwords; proofs are computed here (spec §6.1). */
    suspend fun changePassword(oldPassword: String, newPassword: String) {
        val username = Prefs.username
        val payload =
            """{"old_password":${jsonString(Proof.of(username, oldPassword))},"new_password":${jsonString(Proof.of(username, newPassword))}}"""
        call(
            Request.Builder()
                .url(apiUrl("change-password"))
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
        )
    }

    // -------------------------------------------------------------- browsing

    suspend fun list(path: String, offset: Int, limit: Int = 200, sort: String = "mtime"): ListResult {
        val element = call(
            Request.Builder()
                .url(apiUrl("list", "path" to path, "offset" to offset.toString(), "limit" to limit.toString(), "sort" to sort))
                .get()
                .build()
        )
        return json.decodeFromJsonElement(ListResult.serializer(), element)
    }

    /** Batch delete into the recycle bin (spec §6.6); returns retention days. */
    suspend fun delete(paths: List<String>): Int {
        val items = paths.joinToString(",") { jsonString(it) }
        val element = call(
            Request.Builder()
                .url(apiUrl("delete"))
                .post("""{"paths":[$items]}""".toRequestBody("application/json".toMediaType()))
                .build()
        )
        return element.jsonObject["retention_days"]?.jsonPrimitive?.content?.toIntOrNull() ?: 15
    }

    // ----------------------------------------------------------- management

    /** Create a single-level subdirectory under [path] (spec §6.5). */
    suspend fun mkdir(path: String, name: String) {
        post("mkdir", """{"path":${jsonString(path)},"name":${jsonString(name)}}""")
    }

    /** Rename one entry inside its directory. */
    suspend fun rename(path: String, newName: String) {
        post("rename", """{"path":${jsonString(path)},"new_name":${jsonString(newName)}}""")
    }

    /** Batch move within the user space; [dest] is a relative dir ("" = root). */
    suspend fun move(paths: List<String>, dest: String) {
        val items = paths.joinToString(",") { jsonString(it) }
        post("move", """{"paths":[$items],"dest":${jsonString(dest)}}""")
    }

    /**
     * Pre-check a manifest against [dir] (spec §6.4): entries whose target
     * already exists with the same size come back as "verify" carrying the
     * server sha256; the caller hashes the local copy and skips on equality.
     * Response is index-aligned with [items] (server truncates above 2000).
     */
    suspend fun uploadCheck(
        dir: String,
        items: List<UploadManifestItem>,
    ): List<UploadCheckResult> {
        val filesJson = items.joinToString(",") { item ->
            """{"rel":${jsonString(item.rel)},"size":${item.size},"mtime":${item.mtime}}"""
        }
        val element = post("upload/check", """{"dir":${jsonString(dir)},"files":[$filesJson]}""")
        val filesElement = element.jsonObject["files"] ?: return emptyList()
        return json.decodeFromJsonElement(
            ListSerializer(UploadCheckResult.serializer()), filesElement
        )
    }

    // ----------------------------------------------------------- recycle bin

    /** Recycle-bin entries of the signed-in user + retention days. */
    suspend fun trashList(): Pair<List<TrashEntry>, Int> {
        val element = call(Request.Builder().url(apiUrl("trash")).get().build())
        val entriesElement = element.jsonObject["entries"]
        val entries = if (entriesElement != null) {
            json.decodeFromJsonElement(ListSerializer(TrashEntry.serializer()), entriesElement)
        } else {
            emptyList()
        }
        val retention =
            element.jsonObject["retention_days"]?.jsonPrimitive?.content?.toIntOrNull() ?: 15
        return entries to retention
    }

    suspend fun trashRestore(ids: List<Int>) {
        post("trash/restore", """{"ids":[${ids.joinToString(",")}]}""")
    }

    /** Permanently delete entries (not recoverable). */
    suspend fun trashDelete(ids: List<Int>) {
        post("trash/delete", """{"ids":[${ids.joinToString(",")}]}""")
    }

    // ------------------------------------------------------------- downloads

    /**
     * Streams one file to [dest] via /api/download. [onProgress] receives
     * (bytes written so far, declared total or -1 when unknown); it runs on the
     * IO thread. Returns the total byte count.
     */
    suspend fun download(
        entry: Entry,
        dest: File,
        onProgress: ((transferred: Long, total: Long) -> Unit)? = null,
    ): Long = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl("download", "path" to entry.path))
            .get()
            .build()
        Net.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw httpError(response)
            val body = response.body ?: throw ApiException("no_body", "empty response", response.code)
            val declared = body.contentLength()
            var written = 0L
            var lastReported = -PROGRESS_REPORT_INTERVAL
            dest.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        // Throttle progress emissions: one per 256KB instead of
                        // one per 64KB chunk, so large batches don't spam the UI.
                        if (written - lastReported >= PROGRESS_REPORT_INTERVAL) {
                            lastReported = written
                            onProgress?.invoke(written, declared)
                        }
                    }
                }
            }
            onProgress?.invoke(written, declared)
            written
        }
    }

    /** Full-size URL for the viewer / Coil (Range-capable, cookie-authenticated). */
    fun rawUrl(entry: Entry): String = apiUrl("raw", "path" to entry.path).toString()

    /** Thumbnail URL for the grid (w=400 grid tiles, w=1600 would be for viewer first paint). */
    fun thumbUrl(entry: Entry, width: Int = 400): String =
        apiUrl("thumb", "path" to entry.path, "w" to width.toString()).toString()

    /**
     * Single-shot upload (spec §6.4): stream one picked file to
     * <base>/api/upload?path=&name=. [mtimeMs] optionally carries the capture
     * time (X-File-Mtime, milliseconds); the server prefers EXIF regardless.
     * [size] <= 0 means unknown length (chunked transfer, no progress %).
     */
    suspend fun upload(
        context: Context,
        uri: Uri,
        name: String,
        size: Long,
        mtimeMs: Long,
        targetDir: String,
        onProgress: ((Long) -> Unit)? = null,
    ): Unit = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(apiUrl("upload", "path" to targetDir, "name" to name))
            .post(
                ProgressRequestBody(
                    openStream = {
                        context.contentResolver.openInputStream(uri)
                            ?: throw ApiException("no_stream", "Cannot open $name", -1)
                    },
                    total = size,
                    onProgress = onProgress,
                )
            )
        if (mtimeMs > 0) builder.header("X-File-Mtime", mtimeMs.toString())
        Net.http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw httpError(response)
        }
    }

    /** Streams [openStream] into the request body while reporting progress. */
    private class ProgressRequestBody(
        private val openStream: () -> InputStream,
        private val total: Long,
        private val onProgress: ((Long) -> Unit)?,
    ) : RequestBody() {
        override fun contentType(): MediaType? = "application/octet-stream".toMediaType()

        // -1 → chunked transfer (length unknown up front).
        override fun contentLength(): Long = total

        override fun writeTo(sink: BufferedSink) {
            val input = openStream()
            val buffer = ByteArray(64 * 1024)
            var written = 0L
            var lastReported = -PROGRESS_REPORT_INTERVAL
            try {
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    written += read
                    if (written - lastReported >= PROGRESS_REPORT_INTERVAL) {
                        lastReported = written
                        onProgress?.invoke(written)
                    }
                }
                sink.flush()
            } finally {
                runCatching { input.close() }
            }
            onProgress?.invoke(written)
        }
    }

    // --------------------------------------------------------------- helpers

    private suspend fun post(endpoint: String, payload: String): JsonElement =
        call(
            Request.Builder()
                .url(apiUrl(endpoint))
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
        )

    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    private suspend fun call(request: Request): JsonElement = withContext(Dispatchers.IO) {
        val response = try {
            Net.http.newCall(request).execute()
        } catch (io: Exception) {
            if (io is kotlinx.coroutines.CancellationException) throw io
            throw ApiException("network", "Network request failed: ${io.message}", -1)
        }
        response.use { resp -> parseResponse(resp) }
    }

    private fun parseResponse(response: Response): JsonElement {
        val text = response.body?.string().orEmpty()
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
        val okFlag = (element?.jsonObject?.get("ok")?.jsonPrimitive?.content == "true")
        if (!response.isSuccessful || !okFlag) {
            if (response.code == 401) {
                Session.markSignedOut()
                throw UnauthorizedException("Session expired, please sign in again")
            }
            val error = element?.jsonObject?.get("error")
            val code = error?.jsonObject?.get("code")?.jsonPrimitive?.content ?: "http_${response.code}"
            val message = error?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: if (text.isBlank()) "HTTP ${response.code}" else text.take(200)
            throw ApiException(code, message, response.code)
        }
        return element!!
    }

    private fun httpError(response: Response): Exception {
        if (response.code == 401) {
            Session.markSignedOut()
            return UnauthorizedException("Session expired, please sign in again")
        }
        return ApiException("http_${response.code}", "HTTP ${response.code}", response.code)
    }

    private fun jsonString(value: String): String = json.encodeToString(String.serializer(), value)

    /** Unique temp file name for in-flight downloads. */
    fun tempFileName(entryName: String): String = "${UUID.randomUUID()}_$entryName"
}
/** Progress emissions are throttled to this granularity (bytes). */
private const val PROGRESS_REPORT_INTERVAL = 256 * 1024L
