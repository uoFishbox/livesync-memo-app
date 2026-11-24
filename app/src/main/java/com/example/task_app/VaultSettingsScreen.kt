package com.example.task_app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable
internal fun VaultSettingsScreen(model: VaultViewModel) {
    val current = model.connection
    var replaceConnection by rememberSaveable { mutableStateOf(current == null) }
    var directory by rememberSaveable { mutableStateOf(current?.directory.orEmpty()) }
    var confirmLocalDelete by rememberSaveable { mutableStateOf(false) }
    var confirmResetSync by rememberSaveable { mutableStateOf(false) }
    var showGyazoSettings by rememberSaveable { mutableStateOf(false) }
    // A reset drops the connection while this screen stays composed, so keep the form derived.
    val connect = current == null || replaceConnection
    val back = {
        if (replaceConnection) {
            replaceConnection = false
            model.showSettings(true)
        } else {
            model.showSettings(false)
        }
    }
    BackHandler(enabled = current != null || model.busy) {
        if (current != null && !model.busy) back()
    }

    VaultLayout(
        title = stringResource(if (connect) R.string.vault_connect_title else R.string.vault_sync_settings),
        error = model.error,
        onBack = back.takeIf { current != null },
        backEnabled = !model.busy,
    ) { modifier ->
        Column(
            modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (connect) {
                Text(
                    stringResource(R.string.vault_connect_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (connect) {
                        ConnectionFields(directory, onDirectoryChange = { directory = it }, model = model)
                    } else {
                        FolderField(directory, { directory = it }, enabled = !model.busy)
                        Button(
                            onClick = { model.changeDirectory(directory) },
                            enabled = !model.busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(if (model.busy) R.string.vault_saving else R.string.vault_save))
                        }
                    }
                    if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (!connect) {
                OutlinedButton(
                    onClick = {
                        replaceConnection = true
                        model.showSettings(true)
                    },
                    enabled = !model.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.vault_change_endpoint))
                }
                OutlinedButton(
                    onClick = { showGyazoSettings = true },
                    enabled = !model.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.gyazo_settings))
                }
                BatteryOptimizationSettings(enabled = !model.busy)
                Text(
                    stringResource(R.string.vault_data_management),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DestructiveButton(
                            label = R.string.vault_delete_local_data,
                            enabled = !model.busy,
                        ) { confirmLocalDelete = true }
                        DestructiveButton(
                            label = R.string.vault_reset_sync_settings,
                            enabled = !model.busy,
                        ) { confirmResetSync = true }
                    }
                }
            }
        }
    }

    if (showGyazoSettings) {
        GyazoTokenDialog { showGyazoSettings = false }
    }
    if (confirmLocalDelete) {
        ConfirmationDialog(
            title = R.string.vault_delete_local_data_title,
            body = R.string.vault_delete_local_data_body,
            confirm = R.string.vault_delete,
            onDismiss = { confirmLocalDelete = false },
            onConfirm = {
                confirmLocalDelete = false
                model.clearLocalNotes()
            },
        )
    }
    if (confirmResetSync) {
        ConfirmationDialog(
            title = R.string.vault_reset_sync_settings_title,
            body = R.string.vault_reset_sync_settings_body,
            confirm = R.string.vault_reset,
            onDismiss = { confirmResetSync = false },
            onConfirm = {
                confirmResetSync = false
                model.resetSyncSettings()
            },
        )
    }
}

@Composable
private fun BatteryOptimizationSettings(enabled: Boolean) {
    val context = LocalContext.current
    val powerManager = remember(context) { context.getSystemService(PowerManager::class.java) }
    var exempt by remember(context) {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    var settingsUnavailable by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        exempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(
                if (exempt) R.string.vault_battery_optimization_exempt
                else R.string.vault_battery_optimization_hint,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = {
                settingsUnavailable = try {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    false
                } catch (_: ActivityNotFoundException) {
                    true
                }
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.vault_battery_optimization_settings))
        }
        if (settingsUnavailable) {
            Text(
                stringResource(R.string.vault_battery_optimization_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun DestructiveButton(@StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(label))
    }
}

@Composable
private fun ConfirmationDialog(
    @StringRes title: Int,
    @StringRes body: Int,
    @StringRes confirm: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.vault_cancel)) }
        },
    )
}

@Composable
private fun ConnectionFields(
    directory: String,
    onDirectoryChange: (String) -> Unit,
    model: VaultViewModel,
) {
    var uri by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    OutlinedTextField(
        value = uri,
        onValueChange = { uri = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.vault_uri)) },
        singleLine = true,
        enabled = !model.busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    OutlinedTextField(
        value = passphrase,
        onValueChange = { passphrase = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.vault_passphrase)) },
        singleLine = true,
        enabled = !model.busy,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
    )
    FolderField(directory, onDirectoryChange, enabled = !model.busy)
    Button(
        onClick = { model.connect(uri, passphrase, directory) },
        enabled = !model.busy && uri.isNotBlank() && passphrase.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(if (model.busy) R.string.vault_checking_connection else R.string.vault_connect))
    }
}

@Composable
private fun FolderField(value: String, onValueChange: (String) -> Unit, enabled: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.vault_sync_folder)) },
        placeholder = { Text(stringResource(R.string.vault_folder_example)) },
        supportingText = { Text(stringResource(R.string.vault_folder_hint)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}
