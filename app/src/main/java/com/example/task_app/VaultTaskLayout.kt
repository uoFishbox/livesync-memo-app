package com.example.task_app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch

@Composable
internal fun VaultTaskLayout(
    error: String?,
    tasks: Map<String, NoteTaskList>?,
    busy: Boolean,
    editedPath: String?,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    onOpenNote: (path: String, onOpened: () -> Unit) -> Unit,
    content: @Composable (Modifier, openTasks: () -> Unit) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.vault_tasks_title),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(onClick = { scope.launch { drawer.close() } }) {
                        Text(stringResource(R.string.vault_sync_details_close))
                    }
                }
                if (error != null) {
                    VaultError(error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (tasks.isNullOrEmpty()) {
                        item {
                            val label = if (tasks == null) R.string.vault_tasks_loading else R.string.vault_tasks_empty
                            Text(stringResource(label))
                        }
                    } else {
                        if (tasks.values.any { list -> list.items.any { it.dueAt != null } }) {
                            item(key = "task-reminder-permissions") { TaskReminderPermissions() }
                        }
                        tasks.forEach { (path, noteTasks) ->
                            item(key = path) {
                                Text(path, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                            }
                            itemsIndexed(noteTasks.items) { index, task ->
                                val completeLabel = stringResource(R.string.vault_task_complete, task.sourceText)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = false,
                                        onCheckedChange = { onCompleteTask(path, noteTasks, index) },
                                        enabled = !busy && editedPath != path,
                                        modifier = Modifier.semantics { contentDescription = completeLabel },
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clickable(enabled = !busy, role = Role.Button) {
                                                onOpenNote(path) { scope.launch { drawer.close() } }
                                            }
                                            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(task.title)
                                        task.dueAt?.let { dueAt ->
                                            Text(
                                                "${dueAt.toLocalDate()} ${dueAt.toLocalTime()}",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) {
        VaultLayout(error = error) { modifier ->
            content(modifier) { scope.launch { drawer.open() } }
        }
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
}

@Composable
private fun TaskReminderPermissions() {
    val context = LocalContext.current
    val alarms = remember(context) { context.getSystemService(AlarmManager::class.java) }
    val notifications = remember(context) { context.getSystemService(NotificationManager::class.java) }
    var canSchedule by remember(context) { mutableStateOf(alarms.canScheduleTaskReminders()) }
    var canPost by remember(context) { mutableStateOf(notifications.canPostTaskReminders()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canPost = notifications.canPostTaskReminders()
        VaultSync.get(context).reminders.requestRefresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canSchedule = alarms.canScheduleTaskReminders()
        canPost = notifications.canPostTaskReminders()
    }
    if (canPost && canSchedule) return

    Column {
        Text(
            stringResource(R.string.vault_reminders_permissions),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!canPost) {
            TextButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !notifications.areNotificationsEnabled() && !requested
                ) {
                    requested = true
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val action = if (notifications.areNotificationsEnabled()) {
                        Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    } else {
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    }
                    context.startActivity(
                        Intent(action)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, TASK_REMINDER_CHANNEL),
                    )
                }
            }) {
                Text(stringResource(R.string.vault_reminders_allow_notifications))
            }
        }
        if (!canSchedule && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)),
                )
            }) {
                Text(stringResource(R.string.vault_reminders_allow_alarms))
            }
        }
    }
}
