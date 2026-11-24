package com.example.task_app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object GyazoCredentials {
    private val lock = Mutex()

    suspend fun read(context: Context): String? = withContext(Dispatchers.IO) {
        lock.withLock { record(context).read() }
    }

    suspend fun save(context: Context, token: String?) = withContext(Dispatchers.IO) {
        lock.withLock {
            val record = record(context)
            if (token == null) record.clear() else record.save(token)
        }
    }

    private fun record(context: Context) = EncryptedSettingsFile(context, "gyazo-token")
}

@Composable
internal fun GyazoTokenDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var canRemove by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(context) {
        try {
            token = GyazoCredentials.read(context).orEmpty()
            canRemove = token.isNotEmpty()
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            canRemove = true
            error = R.string.gyazo_token_read_error
        } finally {
            busy = false
        }
    }

    fun save(value: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                GyazoCredentials.save(context, value)
                onDismiss()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = R.string.gyazo_token_save_error
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.gyazo_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gyazo_token_hint))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.gyazo_settings)) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                )
                error?.let { VaultError(stringResource(it)) }
                if (canRemove) {
                    TextButton(onClick = { save(null) }, enabled = !busy) {
                        Text(stringResource(R.string.gyazo_remove_token))
                    }
                }
            }
        },
        confirmButton = {
            val trimmed = token.trim()
            TextButton(
                onClick = { save(trimmed) },
                enabled = !busy && trimmed.isNotEmpty() && trimmed.all { it in '!'..'~' },
            ) {
                Text(stringResource(R.string.vault_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.vault_cancel))
            }
        },
    )
}
