package com.example.task_app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val TASK_REMINDER_CHANNEL = "task-reminders"
private const val SCHEDULED_AT = "scheduled-at"
private val reminderLeadTime = Duration.ofMinutes(30)

internal data class TaskReminder(
    val path: String,
    val index: Int,
    val title: String,
    val dueAt: LocalDateTime,
)

internal data class TaskReminderPlan(
    val next: Instant?,
    val ready: List<TaskReminder>,
)

internal fun planTaskReminders(
    tasks: Map<String, NoteTaskList>,
    now: Instant,
    zone: ZoneId,
    scheduledAt: Instant?,
): TaskReminderPlan {
    var next: Instant? = null
    val ready = mutableListOf<TaskReminder>()
    for ((path, list) in tasks) {
        list.items.forEachIndexed { index, task ->
            val dueAt = task.dueAt ?: return@forEachIndexed
            val due = dueAt.atZone(zone).toInstant()
            val remindAt = due.minus(reminderLeadTime)
            if (remindAt > now) {
                if (next == null || remindAt < next) next = remindAt
            } else if (scheduledAt != null && remindAt >= scheduledAt && due > now) {
                ready.add(TaskReminder(path, index, task.title, dueAt))
            }
        }
    }
    return TaskReminderPlan(next, ready)
}

internal fun AlarmManager.canScheduleTaskReminders(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExactAlarms()

internal fun NotificationManager.canPostTaskReminders(): Boolean =
    areNotificationsEnabled() &&
        getNotificationChannel(TASK_REMINDER_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

internal class TaskReminders(
    private val context: Context,
    private val settings: VaultSettings,
    database: NoteDatabase,
) {
    private val dao = database.notes()
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val schedule = context.getSharedPreferences(TASK_REMINDER_CHANNEL, Context.MODE_PRIVATE)
    private val changes = MutableStateFlow(0L)
    private val lock = Mutex()
    private var installedAt: Instant? = null

    init {
        notifications.createNotificationChannel(
            NotificationChannel(
                TASK_REMINDER_CHANNEL,
                context.getString(R.string.vault_reminders_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        CoroutineScope(Dispatchers.IO).launch {
            database.invalidationTracker.createFlow("Note")
                .combine(changes) { _, _ -> Unit }
                .collect { refresh() }
        }
    }

    fun requestRefresh() {
        changes.update { it + 1 }
    }

    suspend fun refresh(force: Boolean = false) = lock.withLock {
        try {
            if (force) installedAt = null
            if (!alarms.canScheduleTaskReminders() || !notifications.canPostTaskReminders()) {
                installAlarm(null)
                return@withLock
            }
            val connection = settings.read()
            val tasks = if (connection == null) emptyMap() else
                dao.observeSummaries(connection.scope, connection.directoryPrefix)
                    .first().toVaultOverviewData().tasks
            val scheduledAt = schedule.getLong(SCHEDULED_AT, 0L)
                .takeIf { it != 0L }?.let(Instant::ofEpochMilli)
            val plan = planTaskReminders(tasks, Instant.now(), ZoneId.systemDefault(), scheduledAt)
            plan.ready.forEach { post(it) }
            installAlarm(plan.next)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("TaskReminders", "Could not refresh task reminders", error)
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun installAlarm(next: Instant?) {
        val intent = Intent(context, TaskReminderReceiver::class.java)
        val flags = PendingIntent.FLAG_IMMUTABLE
        if (next == null) {
            PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_NO_CREATE)
                ?.let { pending ->
                    alarms.cancel(pending)
                    pending.cancel()
                }
            installedAt = null
            schedule.edit().remove(SCHEDULED_AT).apply()
        } else if (next != installedAt) {
            val pending = PendingIntent.getBroadcast(context, 0, intent, flags)
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending)
            schedule.edit().putLong(SCHEDULED_AT, next.toEpochMilli()).apply()
            installedAt = next
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(reminder: TaskReminder) {
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, TASK_REMINDER_CHANNEL)
            .setSmallIcon(R.drawable.ic_vault_tasks)
            .setContentTitle(reminder.title)
            .setContentText(
                context.getString(
                    R.string.vault_reminders_due, reminder.dueAt.toLocalDate(), reminder.dueAt.toLocalTime(),
                ),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        notifications.notify("${reminder.path}:${reminder.dueAt}", reminder.index, notification)
    }
}

class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                VaultSync.get(context).reminders.refresh(force = true)
            } finally {
                pending.finish()
            }
        }
    }
}
