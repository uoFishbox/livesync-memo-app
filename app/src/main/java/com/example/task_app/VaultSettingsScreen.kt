package com.example.task_app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultSettingsScreen(model: VaultViewModel) {
    val current = model.connection
    var replaceConnection by rememberSaveable { mutableStateOf(current == null) }
    var directory by rememberSaveable { mutableStateOf(current?.directory.orEmpty()) }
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
        title = stringResource(if (replaceConnection) R.string.vault_connect_title else R.string.vault_sync_settings),
        error = model.error,
        onBack = back.takeIf { current != null },
        backEnabled = !model.busy,
    ) { modifier ->
        Column(
            modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (replaceConnection) {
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
                    if (replaceConnection) {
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
            if (!replaceConnection) {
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
            }
        }
    }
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
