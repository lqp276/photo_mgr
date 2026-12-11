package com.husky.album.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.husky.album.data.Api
import com.husky.album.data.Prefs
import com.husky.album.data.Session
import kotlinx.coroutines.launch

/**
 * Forced password change after first login / admin reset (spec §6.1).
 * Client-side rules mirror the spec: >= 8 chars, different from username,
 * new != old. The server only sees proofs, so these checks live here.
 */
@Composable
fun ChangePasswordScreen() {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val username = Prefs.username

    fun submit() {
        if (busy) return
        val validation = when {
            oldPassword.isEmpty() -> "Please enter the current password"
            newPassword.length < 8 -> "The new password must be at least 8 characters"
            newPassword == username -> "The new password cannot be the same as the username"
            newPassword == oldPassword -> "The new password cannot be the same as the current password"
            newPassword != confirmPassword -> "The two new passwords do not match"
            else -> null
        }
        if (validation != null) {
            error = validation
            return
        }
        error = null
        busy = true
        scope.launch {
            try {
                Api.changePassword(oldPassword, newPassword)
                // The server revokes the session on password change (signed_out=true).
                Session.logout()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.readableMessage()
            } finally {
                busy = false
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Change password", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Account $username must change its password before first use",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))

            PasswordField("Current password", oldPassword) { oldPassword = it; error = null }
            Spacer(Modifier.height(12.dp))
            PasswordField("New password (at least 8 characters)", newPassword) { newPassword = it; error = null }
            Spacer(Modifier.height(12.dp))
            PasswordField("Confirm new password", confirmPassword, imeAction = ImeAction.Done, onImeDone = { submit() }) {
                confirmPassword = it; error = null
            }

            if (error != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = error!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = { submit() },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(if (busy) "Changing…" else "Confirm change")
            }
        }
    }
}

@Composable
private fun PasswordField(
    label: String,
    value: String,
    imeAction: ImeAction = ImeAction.Next,
    onImeDone: (() -> Unit)? = null,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = { onImeDone?.invoke() },
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}