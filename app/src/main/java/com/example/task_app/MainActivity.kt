package com.example.task_app

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.task_app.ui.theme.TaskappTheme

class MainActivity : ComponentActivity() {
    private val model: VaultViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val startedAt = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        var loggedReachable = false
        var loggedSynced = false
        enableEdgeToEdge()
        setContent {
            TaskappTheme {
                val connection = model.connection
                when {
                    model.loading -> VaultLoadingScreen(model.error)
                    connection == null || model.endpointSettings -> VaultSettingsScreen(model)
                    else -> key(connection.scope, connection.directory) {
                        VaultScreen(model, connection, lifecycle) { status ->
                            if (debug && (status == RemoteSyncStatus.Listing || status == RemoteSyncStatus.Current)) {
                                val elapsed = SystemClock.elapsedRealtime() - startedAt
                                if (!loggedReachable) {
                                    Log.d("VaultStartup", "CouchDB reachable after $elapsed ms")
                                    loggedReachable = true
                                }
                                if (status == RemoteSyncStatus.Current && !loggedSynced) {
                                    Log.d("VaultStartup", "Notes current after $elapsed ms")
                                    loggedSynced = true
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultScreen(
    model: VaultViewModel,
    connection: VaultConnection,
    lifecycle: Lifecycle,
    onStatus: (RemoteSyncStatus) -> Unit,
) {
    val notesFlow = remember(connection, model) { model.repository.notes(connection) }
    val notes by notesFlow.collectAsState(initial = null)
    val uploads = remember(connection, model) { model.uploadStatus(connection) }
    val uploadStatus by uploads.collectAsState(initial = UploadSyncStatus.Idle)
    var status by remember(connection) { mutableStateOf<RemoteSyncStatus>(RemoteSyncStatus.Checking) }
    LaunchedEffect(connection, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var flushed = false
            try {
                model.repository.observeRemote(connection) { next ->
                    status = next
                    onStatus(next)
                    when (next) {
                        is RemoteSyncStatus.Retrying -> flushed = false
                        RemoteSyncStatus.Current -> {
                            model.markRemoteCurrent()
                            if (!flushed) {
                                flushed = true
                                model.flush()
                            }
                        }
                        else -> Unit
                    }
                }
            } finally {
                status = RemoteSyncStatus.Checking
            }
        }
    }

    val screenState = rememberSaveableStateHolder()
    val path = model.path
    if (path == null) {
        screenState.SaveableStateProvider("overview") {
            VaultOverview(
                directory = connection.directory,
                status = status,
                uploadStatus = uploadStatus,
                lastRemoteCheckAt = model.lastRemoteCheckAt,
                notes = notes,
                error = model.error,
                onOpen = { model.open(it) },
                onSettings = { model.showSettings(true) },
            )
        }
    } else {
        VaultEditor(
            path = path,
            note = notes?.firstOrNull { it.path == path },
            loading = notes == null,
            model = model,
        )
    }
}
