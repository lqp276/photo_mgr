package com.husky.album.data

import android.content.Context
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Shared HTTP plumbing: one OkHttpClient with the persistent cookie jar and a
 * CSRF interceptor, used both by [Api] and by Coil (thumbnails must carry the
 * session cookie too).
 */
object Net {

    lateinit var cookieJar: PrefsCookieJar
        private set

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .addInterceptor(CsrfInterceptor())
            .build()
    }

    fun init(context: Context) {
        Prefs.init(context)
        cookieJar = PrefsCookieJar(context)
    }

    /** Adds X-CSRF-Token to every non-GET request (spec §6.1 / §8). */
    private class CsrfInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val method = request.method
            val token = Prefs.csrfToken
            val needsToken =
                method != "GET" && method != "HEAD" &&
                    !token.isNullOrEmpty() && request.header("X-CSRF-Token") == null
            val finalRequest: Request =
                if (needsToken) request.newBuilder().header("X-CSRF-Token", token).build()
                else request
            return chain.proceed(finalRequest)
        }
    }
}

/** Builds <base>/api/<endpoint> URLs with query parameters. */
internal fun apiUrl(endpoint: String, vararg params: Pair<String, String?>): okhttp3.HttpUrl {
    val raw = Prefs.baseUrl
    val uri = try {
        java.net.URI(raw)
    } catch (invalid: Exception) {
        throw IllegalArgumentException("服务器地址无效：$raw")
    }
    val host = uri.host ?: throw IllegalArgumentException("服务器地址无效：$raw")
    val builder = okhttp3.HttpUrl.Builder()
        .scheme(uri.scheme ?: "http")
        .host(host)
    if (uri.port != -1) builder.port(uri.port)
    builder.encodedPath((uri.path ?: "").trimEnd('/') + "/api/" + endpoint)
    for ((key, value) in params) {
        if (value != null) builder.addQueryParameter(key, value)
    }
    return builder.build()
}

/** Server-side failure with a semantic status and error code (spec §7 envelope). */
class ApiException(
    val code: String,
    message: String,
    val status: Int,
) : Exception(message)

/** Thrown when the server answers 401 — the session expired or was revoked. */
class UnauthorizedException(message: String) : Exception(message)