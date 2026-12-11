package com.husky.album.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.husky.album.data.Api
import com.husky.album.data.Net
import com.husky.album.data.Session
import com.husky.album.ui.auth.ChangePasswordScreen
import com.husky.album.ui.auth.LoginScreen
import com.husky.album.ui.browse.MainScaffold

@Composable
fun AppRoot() {
    val status by Session.status.collectAsStateWithLifecycle()
    when (val current = status) {
        Session.Status.Unknown -> {
            LaunchedEffect(Unit) { probeSession() }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        Session.Status.SignedOut -> LoginScreen()

        is Session.Status.SignedIn ->
            if (current.user.must_change_password) {
                ChangePasswordScreen()
            } else {
                MainScaffold(username = current.user.username)
            }
    }
}

/**
 * Startup session probe: if persisted cookies exist, verify them with /api/me;
 * anything else (no cookies, 401, network error) lands on the login screen.
 */
private suspend fun probeSession() {
    try {
        if (Net.cookieJar.hasCookies()) {
            val me = Api.me()
            Session.signedIn(me.user)
        } else {
            Session.markSignedOut()
        }
    } catch (error: Exception) {
        Session.markSignedOut()
    }
}