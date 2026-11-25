package com.example.task_app

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.Toast
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val ACTION_ADD_WIDGET_EVENT = "com.example.task_app.action.ADD_WIDGET_EVENT"
internal const val ACTION_OPEN_WIDGET_NOTE = "com.example.task_app.action.OPEN_WIDGET_NOTE"
private const val ACTION_COMPLETE_WIDGET_TASK = "com.example.task_app.action.COMPLETE_WIDGET_TASK"
private const val ACTION_SYNC_WIDGET = "com.example.task_app.action.SYNC_WIDGET"
private const val EXTRA_WIDGET_TASK_DRAFT_ID = "com.example.task_app.extra.WIDGET_TASK_DRAFT_ID"
private const val EXTRA_WIDGET_TASK_REMOTE_REVISION = "com.example.task_app.extra.WIDGET_TASK_REMOTE_REVISION"
private const val EXTRA_WIDGET_NOTE_SCOPE = "com.example.task_app.extra.WIDGET_NOTE_SCOPE"
private const val EXTRA_WIDGET_NOTE_PATH = "com.example.task_app.extra.WIDGET_NOTE_PATH"
private const val EXTRA_WIDGET_TASK_INDEX = "com.example.task_app.extra.WIDGET_TASK_INDEX"
private const val EXTRA_WIDGET_TASK_SOURCE = "com.example.task_app.extra.WIDGET_TASK_SOURCE"
private const val EXTRA_WIDGET_EVENT_LINE = "com.example.task_app.extra.WIDGET_EVENT_LINE"
private const val EXTRA_WIDGET_EVENT_SOURCE = "com.example.task_app.extra.WIDGET_EVENT_SOURCE"

// A collection shares one PendingIntent template for opening notes and completing tasks.
class AllEntriesWidgetClickActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        when (intent.action) {
            ACTION_OPEN_WIDGET_NOTE -> {
                val target = intent.extras?.widgetNoteTarget()
                if (target != null) {
                    val openNote = Intent(this, MainActivity::class.java).apply {
                        action = ACTION_OPEN_WIDGET_NOTE
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtras(target.toBundle())
                    }
                    startActivity(openNote)
                }
            }
            ACTION_COMPLETE_WIDGET_TASK -> sendBroadcast(Intent(this, AllEntriesWidgetProvider::class.java).apply {
                action = ACTION_COMPLETE_WIDGET_TASK
                intent.extras?.let { putExtras(it) }
            })
        }
        finish()
    }
}

private val monthFormat = DateTimeFormatter.ofPattern("M月", Locale.JAPANESE)
private val weekdayFormat = DateTimeFormatter.ofPattern("E", Locale.JAPANESE)
private val dateFormat = DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPANESE)

class AllEntriesWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> runWidgetAction(context) {
                refreshAllEntriesWidgets(context)
                null
            }
            ACTION_COMPLETE_WIDGET_TASK -> completeTask(context, intent)
            ACTION_SYNC_WIDGET -> syncNotes(context)
        }
    }

    private fun completeTask(context: Context, intent: Intent) {
        val (scope, location) = intent.extras?.widgetNoteTarget() ?: return
        if (location !is TaskLocation) return
        if (!intent.hasExtra(EXTRA_WIDGET_TASK_DRAFT_ID) || !intent.hasExtra(EXTRA_WIDGET_TASK_REMOTE_REVISION)) return
        val draftId = intent.getStringExtra(EXTRA_WIDGET_TASK_DRAFT_ID)
        val remoteRevision = intent.getStringExtra(EXTRA_WIDGET_TASK_REMOTE_REVISION)
        runWidgetAction(context, R.string.vault_task_complete_error) {
            val saved = VaultSync.get(context).completeWidgetTask(scope, location, draftId, remoteRevision)
            if (saved) {
                null
            } else {
                refreshAllEntriesWidgets(context)
                R.string.vault_task_changed
            }
        }
    }

    private fun syncNotes(context: Context) {
        runWidgetAction(context, R.string.all_entries_widget_sync_error) {
            if (VaultSync.get(context).scheduleManualSync()) R.string.all_entries_widget_sync_queued
            else R.string.all_entries_widget_not_connected
        }
    }

    private fun runWidgetAction(context: Context, errorMessage: Int? = null, action: suspend () -> Int?) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val message = try {
                    action()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("AllEntriesWidget", "Widget action failed", error)
                    errorMessage
                }
                if (message != null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        runWidgetAction(context) {
            updateAllEntriesWidgets(context, manager, appWidgetIds)
            null
        }
    }
}

private val widgetUpdate = Mutex()

internal suspend fun refreshAllEntriesWidgets(context: Context, fullUpdate: Boolean = true) {
    val manager = AppWidgetManager.getInstance(context)
    val ids = manager.getAppWidgetIds(ComponentName(context, AllEntriesWidgetProvider::class.java))
    updateAllEntriesWidgets(context, manager, ids, fullUpdate)
}

@Suppress("DEPRECATION")
private suspend fun updateAllEntriesWidgets(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    fullUpdate: Boolean = true,
) {
    if (ids.isEmpty()) return
    widgetUpdate.withLock {
        val views = RemoteViews(context.packageName, R.layout.schedule_widget)
        views.bindLastSyncTime(context)
        if (fullUpdate) {
            views.bindWidgetActions(context)
            manager.updateAppWidget(ids, views)
            manager.notifyAppWidgetViewDataChanged(ids, R.id.schedule_widget_list)
        } else {
            manager.partiallyUpdateAppWidget(ids, views)
        }
    }
}

private suspend fun RemoteViews.bindLastSyncTime(context: Context) {
    val lastSync = try {
        val sync = VaultSync.get(context)
        sync.settings.read()?.let { sync.repository.lastSyncedAt(it) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w("AllEntriesWidget", "Could not read the last sync time", error)
        null
    }
    setViewVisibility(R.id.schedule_widget_sync_unknown, if (lastSync == null) View.VISIBLE else View.GONE)
    setViewVisibility(R.id.schedule_widget_last_sync, if (lastSync == null) View.GONE else View.VISIBLE)
    setChronometer(
        R.id.schedule_widget_last_sync,
        lastSync?.let { widgetLastSyncBase(it, System.currentTimeMillis(), SystemClock.elapsedRealtime()) } ?: 0L,
        context.getString(R.string.all_entries_widget_sync_elapsed),
        lastSync != null,
    )
}

internal fun widgetLastSyncBase(lastSync: Long, now: Long, elapsed: Long): Long =
    elapsed - (now - lastSync).coerceAtLeast(0)

@Suppress("DEPRECATION")
private fun RemoteViews.bindWidgetActions(context: Context) {
    val openApp = PendingIntent.getActivity(
        context, 0, Intent.makeMainActivity(ComponentName(context, MainActivity::class.java)),
        PendingIntent.FLAG_IMMUTABLE,
    )
    val syncNotes = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AllEntriesWidgetProvider::class.java).setAction(ACTION_SYNC_WIDGET),
        PendingIntent.FLAG_IMMUTABLE,
    )
    val addEvent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).apply {
            action = ACTION_ADD_WIDGET_EVENT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_IMMUTABLE,
    )
    val rowClick = PendingIntent.getActivity(
        context,
        0,
        Intent(context, AllEntriesWidgetClickActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        PendingIntent.FLAG_MUTABLE,
    )
    setTextViewText(R.id.schedule_widget_month, LocalDate.now().format(monthFormat))
    setOnClickPendingIntent(R.id.schedule_widget_month, openApp)
    setOnClickPendingIntent(R.id.schedule_widget_sync, syncNotes)
    setOnClickPendingIntent(R.id.schedule_widget_add, addEvent)
    setRemoteAdapter(R.id.schedule_widget_list, Intent(context, AllEntriesWidgetService::class.java))
    setPendingIntentTemplate(R.id.schedule_widget_list, rowClick)
}

class AllEntriesWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = AllEntriesWidgetFactory(applicationContext)
}

internal class VaultWidgetUpdates(context: Context, database: NoteDatabase) {
    private val connectionChanges = MutableStateFlow(0L)

    init {
        val scope = CoroutineScope(Dispatchers.IO)
        scope.launch {
            database.invalidationTracker.createFlow("SyncCursor", emitInitialState = false)
                .collect { refreshAllEntriesWidgets(context, fullUpdate = false) }
        }
        scope.launch {
            database.invalidationTracker.createFlow("Note")
                .combine(connectionChanges) { _, _ -> Unit }
                .collect {
                    refreshAllEntriesWidgets(context)
                }
        }
    }

    fun connectionChanged() {
        connectionChanges.update { it + 1 }
    }
}

internal data class WidgetNoteTarget(val scope: String, val location: NoteLineLocation) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(EXTRA_WIDGET_NOTE_SCOPE, scope)
        putString(EXTRA_WIDGET_NOTE_PATH, location.path)
        when (location) {
            is TaskLocation -> {
                putInt(EXTRA_WIDGET_TASK_INDEX, location.index)
                putString(EXTRA_WIDGET_TASK_SOURCE, location.sourceText)
            }
            is EventLocation -> {
                putInt(EXTRA_WIDGET_EVENT_LINE, location.line.number)
                putString(EXTRA_WIDGET_EVENT_SOURCE, location.line.text)
            }
        }
    }
}

internal fun Bundle.widgetNoteTarget(): WidgetNoteTarget? {
    val scope = getString(EXTRA_WIDGET_NOTE_SCOPE) ?: return null
    val path = getString(EXTRA_WIDGET_NOTE_PATH)?.takeIf { it.isNotBlank() } ?: return null
    val line = getInt(EXTRA_WIDGET_EVENT_LINE)
    if (line > 0) {
        val source = getString(EXTRA_WIDGET_EVENT_SOURCE) ?: return null
        return WidgetNoteTarget(scope, EventLocation(path, MarkdownSourceLine(line, source)))
    }
    val index = getInt(EXTRA_WIDGET_TASK_INDEX, -1)
    if (index < 0) return null
    val source = getString(EXTRA_WIDGET_TASK_SOURCE) ?: return null
    return WidgetNoteTarget(scope, TaskLocation(path, index, source))
}

internal data class AllEntriesWidgetRow(
    val date: LocalDate?,
    val entry: DayTimelineEntry? = null,
    val showDate: Boolean = true,
)

internal fun allEntriesWidgetRows(notes: List<WidgetNoteEntries>, today: LocalDate): List<AllEntriesWidgetRow> {
    val days = sortedMapOf<LocalDate?, MutableList<DayTimelineEntry>>(nullsLast())
    days[today] = mutableListOf()
    for (note in notes) {
        val date = note.path.dailyNoteDate()
        if (note.taskTitles.isNotEmpty()) {
            val entries = days.getOrPut(date) { mutableListOf() }
            val tasks = NoteTaskList(
                note.taskTitles.lines().map { it.toNoteTask(date) },
                note.draftId,
                note.remoteRevision,
            )
            tasks.items.forEachIndexed { index, task ->
                entries.add(
                    DayTimelineEntry(
                        location = TaskLocation(note.path, index, task.sourceText),
                        title = task.title,
                        start = task.dueAt?.toLocalTime(),
                        end = task.endTime,
                        completion = TimelineTaskCompletion(tasks, index),
                    ),
                )
            }
        }
        val body = note.eventBody
        if (date != null && date >= today && body != null) {
            val events = DailyNoteBody(note.path, body).toTimelineEvents()
            if (events.isNotEmpty()) days.getOrPut(date) { mutableListOf() }.addAll(events)
        }
    }
    return buildList {
        for ((date, entries) in days) {
            if (entries.isEmpty()) {
                add(AllEntriesWidgetRow(date))
                continue
            }
            entries.sortWith(compareBy(nullsLast()) { it.start })
            entries.forEachIndexed { index, entry ->
                add(AllEntriesWidgetRow(date, entry, showDate = index == 0))
            }
        }
    }
}

private data class AllEntriesWidgetData(
    val today: LocalDate = LocalDate.now(),
    val scope: String = "",
    val rows: List<AllEntriesWidgetRow> = emptyList(),
    val message: Int = R.string.schedule_widget_empty_day,
)

private class AllEntriesWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var data = AllEntriesWidgetData()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        val today = LocalDate.now()
        data = try {
            runBlocking(Dispatchers.IO) {
                val sync = VaultSync.get(context)
                val connection = sync.settings.read() ?: return@runBlocking AllEntriesWidgetData(
                    today = today, rows = listOf(AllEntriesWidgetRow(today)),
                    message = R.string.all_entries_widget_not_connected,
                )
                AllEntriesWidgetData(
                    today, connection.cursorScope,
                    allEntriesWidgetRows(sync.repository.widgetEntries(connection, today), today),
                )
            }
        } catch (error: Exception) {
            Log.w("AllEntriesWidget", "Could not load timeline entries", error)
            AllEntriesWidgetData(
                today = today, rows = listOf(AllEntriesWidgetRow(today)), message = R.string.all_entries_widget_load_error,
            )
        }
    }

    override fun onDestroy() {
        data = AllEntriesWidgetData()
    }

    override fun getCount(): Int = data.rows.size
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
    override fun getLoadingView(): RemoteViews? = null

    override fun getViewAt(position: Int): RemoteViews? {
        val snapshot = data
        val row = snapshot.rows.getOrNull(position) ?: return null
        val entry = row.entry
        val title = entry?.title ?: context.getString(snapshot.message)
        val details = entry?.let {
            val type = context.getString(
                when (it.location) {
                    is TaskLocation -> R.string.vault_timeline_task
                    is EventLocation -> R.string.vault_timeline_event
                },
            )
            val time = it.start?.let { start ->
                val startLabel = start.format(timeFormat)
                val endLabel = it.end?.format(timeFormat)
                if (endLabel == null) startLabel
                else context.getString(R.string.schedule_widget_time_range, startLabel, endLabel)
            }
            listOfNotNull(type, time).joinToString(" · ")
        }
        val date = row.date
        val today = date == snapshot.today
        val dateLabel = if (date == null) {
            context.getString(R.string.all_entries_widget_undated)
        } else {
            val day = if (date.month == snapshot.today.month && date.year == snapshot.today.year) {
                date.dayOfMonth.toString()
            } else {
                "${date.monthValue}/${date.dayOfMonth}"
            }
            "${date.format(weekdayFormat)}\n$day"
        }
        return RemoteViews(context.packageName, R.layout.schedule_widget_row).apply {
            setViewVisibility(R.id.schedule_widget_date, if (row.showDate) View.VISIBLE else View.INVISIBLE)
            val dateView = if (today) R.id.schedule_widget_today_label else R.id.schedule_widget_date_label
            setTextViewText(dateView, dateLabel)
            setViewVisibility(R.id.schedule_widget_today_label, if (today) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.schedule_widget_date_label, if (today) View.GONE else View.VISIBLE)
            val empty = entry == null
            val titleView = if (empty) R.id.schedule_widget_empty_title else R.id.schedule_widget_row_title
            setTextViewText(titleView, title)
            setViewVisibility(R.id.schedule_widget_empty_title, if (empty) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.schedule_widget_row_title, if (empty) View.GONE else View.VISIBLE)
            setTextViewText(R.id.schedule_widget_row_details, details)
            setViewVisibility(R.id.schedule_widget_row_details, if (details == null) View.GONE else View.VISIBLE)
            setContentDescription(
                R.id.schedule_widget_row_content,
                listOfNotNull(date?.format(dateFormat) ?: dateLabel, title, details).joinToString("、"),
            )
            val card = if (empty) R.drawable.schedule_widget_empty_card else R.drawable.schedule_widget_card
            setInt(R.id.schedule_widget_row_card, "setBackgroundResource", card)

            val target = entry?.let { WidgetNoteTarget(snapshot.scope, it.location) }
            val openNote = target?.let { Intent(ACTION_OPEN_WIDGET_NOTE).putExtras(it.toBundle()) }
            setOnClickFillInIntent(R.id.schedule_widget_row, openNote)
            setOnClickFillInIntent(R.id.schedule_widget_row_content, openNote)

            val completion = entry?.completion
            val completeTask = if (completion != null && target != null) {
                Intent(ACTION_COMPLETE_WIDGET_TASK).putExtras(target.toBundle())
                    .putExtra(EXTRA_WIDGET_TASK_DRAFT_ID, completion.list.draftId)
                    .putExtra(EXTRA_WIDGET_TASK_REMOTE_REVISION, completion.list.remoteRevision)
            } else {
                null
            }
            setViewVisibility(
                R.id.schedule_widget_complete_task,
                if (completeTask == null) View.GONE else View.VISIBLE,
            )
            setContentDescription(R.id.schedule_widget_complete_task, context.getString(R.string.vault_task_complete, title))
            setOnClickFillInIntent(R.id.schedule_widget_complete_task, completeTask)
        }
    }
}
