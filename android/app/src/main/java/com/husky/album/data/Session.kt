package com.husky.album.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide session state. The UI observes [status]; the API layer flips it to
 * [Status.SignedOut] whenever the server answers 401.
 */
object Session {

    sealed interface Status {
        /** Startup probe not finished yet. */
        data object Unknown : Status

        /** No valid session; login screen required. */
        data object SignedOut : Status

        data class SignedIn(val user: ApiUser) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Unknown)
    val status: StateFlow<Status> = _status.asStateFlow()

    fun signedIn(user: ApiUser) {
        _status.value = Status.SignedIn(user)
    }

    fun markSignedOut() {
        if (_status.value !is Status.SignedOut) {
            _status.value = Status.SignedOut
        }
    }

    /** Full local logout: clear cookies + csrf, then flip state. */
    fun logout() {
        Net.cookieJar.clear()
        Prefs.csrfToken = null
        markSignedOut()
    }
}