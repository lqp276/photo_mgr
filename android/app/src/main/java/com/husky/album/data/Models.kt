package com.husky.album.data

import kotlinx.serialization.Serializable

/** User object returned by /api/login and /api/me. */
@Serializable
data class ApiUser(
    val username: String,
    val is_admin: Boolean = false,
    val must_change_password: Boolean = false,
)

/** One directory entry from /api/list (spec §6.3 / storage._entry). */
@Serializable
data class Entry(
    val name: String,
    val path: String,
    val is_dir: Boolean = false,
    val is_symlink: Boolean = false,
    val size: Long = 0,
    /** Server-local capture time (EXIF-derived); 0 when stat failed. */
    val mtime: Long = 0,
    /** dir | image | video | file */
    val kind: String = "file",
    val thumb: Boolean = false,
    val inline: Boolean = false,
)

/** /api/list payload. */
@Serializable
data class ListResult(
    val path: String = "",
    val parent: String? = null,
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 0,
    val has_more: Boolean = false,
    val entries: List<Entry> = emptyList(),
)

/** /api/login payload. */
@Serializable
data class LoginResult(
    val user: ApiUser,
    val csrf: String = "",
    val base_path: String = "",
    val version: String = "",
)

/** /api/me payload (extra fields the app does not use yet are ignored). */
@Serializable
data class MeResult(
    val user: ApiUser,
    val csrf: String = "",
    val base_path: String = "",
    val version: String = "",
)

/** Error envelope: {"ok":false,"error":{"code":...,"message":...}} */
@Serializable
data class ApiErrorBody(val code: String = "", val message: String = "")

/** One recycle-bin entry (GET /api/trash rows, spec §6.6). */
@Serializable
data class TrashEntry(
    val id: Int,
    /** Original path inside the user space. */
    val path: String = "",
    val name: String = "",
    val is_dir: Boolean = false,
    val size_bytes: Long = 0,
    /** Deletion time, epoch seconds. */
    val deleted_at: Long = 0,
    /** Purge deadline, epoch seconds. */
    val purge_after: Long = 0,
)

/** One entry of the upload pre-check manifest (spec §6.4). */
@Serializable
data class UploadManifestItem(
    val rel: String,
    val size: Long,
    /** File mtime in seconds; informational, the server keys on size. */
    val mtime: Long = 0,
)

/** Per-file verdict from /api/upload/check, aligned by index with the request. */
@Serializable
data class UploadCheckResult(
    val rel: String = "",
    /** upload | verify | error */
    val state: String = "upload",
    /** Server sha256, present when state == "verify". */
    val hash: String = "",
    val error: String = "",
)