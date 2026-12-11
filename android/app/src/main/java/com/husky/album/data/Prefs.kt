package com.husky.album.data

import android.content.Context

/** Simple key-value store for app settings and session metadata. */
object Prefs {
    private const val FILE = "myalbum_prefs"

    /** Public entry of the album service (frp tunnel, plain HTTP). */
    const val DEFAULT_BASE_URL = "http://121.41.8.81:9188/my_album/"

    private lateinit var prefs: android.content.SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }
    }

    /** Server base URL without trailing slash, e.g. http://121.41.8.81:9188/my_album */
    var baseUrl: String
        get() = (prefs.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL).trimEnd('/')
        set(value) {
            prefs.edit().putString("base_url", value.trim().trimEnd('/')).apply()
        }

    /** Last logged-in username, pre-filled on the login screen. */
    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(value) {
            prefs.edit().putString("username", value).apply()
        }

    /** CSRF token from the last login / me() response; sent on every mutating request. */
    var csrfToken: String?
        get() = prefs.getString("csrf", null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("csrf") else putString("csrf", value)
            }.apply()
        }
}