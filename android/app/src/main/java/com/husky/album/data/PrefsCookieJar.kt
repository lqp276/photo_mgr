package com.husky.album.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Cookie jar that persists session cookies in SharedPreferences so the login
 * survives app restarts. The server session cookie is host-only with
 * Path=/my_album, which OkHttp matches against request URLs normally.
 */
class PrefsCookieJar(context: Context) : CookieJar {

    private val prefs =
        context.applicationContext.getSharedPreferences("myalbum_cookies", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Serializable
    private data class StoredCookie(
        val name: String,
        val value: String,
        val expiresAt: Long,
        val path: String,
        val domain: String,
        val hostOnly: Boolean,
        val secure: Boolean,
        val httpOnly: Boolean,
    )

    private val cookieListSerializer = ListSerializer(StoredCookie.serializer())

    fun hasCookies(): Boolean =
        synchronized(lock) { (prefs.getString("cookies", null) ?: "").isNotBlank() }

    fun clear() {
        synchronized(lock) { prefs.edit().clear().apply() }
    }

    private fun load(): List<StoredCookie> {
        val raw = prefs.getString("cookies", null) ?: return emptyList()
        return runCatching { json.decodeFromString(cookieListSerializer, raw) }
            .getOrDefault(emptyList())
    }

    private fun save(cookies: List<StoredCookie>) {
        val text = json.encodeToString(cookieListSerializer, cookies)
        prefs.edit().putString("cookies", text).apply()
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(lock) {
            val stored = load().toMutableList()
            for (cookie in cookies) {
                stored.removeAll {
                    it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                }
                stored.add(
                    StoredCookie(
                        name = cookie.name,
                        value = cookie.value,
                        expiresAt = cookie.expiresAt,
                        path = cookie.path,
                        domain = cookie.domain,
                        hostOnly = cookie.hostOnly,
                        secure = cookie.secure,
                        httpOnly = cookie.httpOnly,
                    )
                )
            }
            save(stored)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            return load()
                .filter { it.expiresAt > now && it.matches(url) }
                .map { stored ->
                    val builder = Cookie.Builder()
                        .name(stored.name)
                        .value(stored.value)
                        .expiresAt(stored.expiresAt)
                        .path(stored.path)
                    if (stored.hostOnly) builder.hostOnlyDomain(stored.domain)
                    else builder.domain(stored.domain)
                    if (stored.secure) builder.secure()
                    if (stored.httpOnly) builder.httpOnly()
                    builder.build()
                }
        }
    }

    /** RFC 6265 domain / path / secure matching, kept local to avoid okhttp internals. */
    private fun StoredCookie.matches(url: HttpUrl): Boolean {
        val host = url.host
        val domainOk =
            if (hostOnly) {
                host.equals(domain, ignoreCase = true)
            } else {
                host.equals(domain, ignoreCase = true) ||
                    host.endsWith("." + domain, ignoreCase = true)
            }
        if (!domainOk) return false

        val reqPath = url.encodedPath.ifEmpty { "/" }
        val pathOk =
            reqPath == path ||
                (reqPath.startsWith(path) && (path.endsWith("/") || reqPath[path.length] == '/'))
        if (!pathOk) return false

        if (secure && url.scheme != "https") return false
        return true
    }
}