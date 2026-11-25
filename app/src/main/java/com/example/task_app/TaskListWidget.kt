package com.example.task_app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

internal const val ACTION_OPEN_WIDGET_NOTE = "com.example.task_app.action.OPEN_WIDGET_NOTE"
private const val EXTRA_WIDGET_NOTE_SCOPE = "com.example.task_app.extra.WIDGET_NOTE_SCOPE"
private const val EXTRA_WIDGET_NOTE_PATH = "com.example.task_app.extra.WIDGET_NOTE_PATH"
private const val EXTRA_WIDGET_TASK_INDEX = "com.example.task_app.extra.WIDGET_TASK_INDEX"
private const val EXTRA_WIDGET_TASK_SOURCE = "com.example.task_app.extra.WIDGET_TASK_SOURCE"
private const val EXTRA_WIDGET_EVENT_LINE = "com.example.task_app.extra.WIDGET_EVENT_LINE"
private const val EXTRA_WIDGET_EVENT_SOURCE = "com.example.task_app.extra.WIDGET_EVENT_SOURCE"

internal fun widgetOpenNotePendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java).apply {
        action = ACTION_OPEN_WIDGET_NOTE
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    },
    PendingIntent.FLAG_MUTABLE,
)

class TaskListWidgetProvider : AppWidgetProvider() {
    @Suppress("DEPRECATION")
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent.makeMainActivity(ComponentName(context, MainActivity::class.java)),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val views = RemoteViews(context.packageName, R.layout.task_list_widget).apply {
            setRemoteAdapter(R.id.task_widget_list, Intent(context, TaskListWidgetService::class.java))
            setEmptyView(R.id.task_widget_list, R.id.task_widget_empty)
            setPendingIntentTemplate(R.id.task_widget_list, widgetOpenNotePendingIntent(context))
            setOnClickPendingIntent(R.id.task_widget_header, openApp)
        }
        manager.updateAppWidget(appWidgetIds, views)
        manager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.task_widget_list)
    }
}

internal class VaultWidgetUpdates(context: Context, database: NoteDatabase) {
    private val connectionChanges = MutableStateFlow(0L)

    init {
        CoroutineScope(Dispatchers.IO).launch {
            database.invalidationTracker.createFlow("Note")
                .combine(connectionChanges) { _, _ -> Unit }
                .collect {
                    val manager = AppWidgetManager.getInstance(context)
                    val ids = manager.getAppWidgetIds(ComponentName(context, TaskListWidgetProvider::class.java))
                    if (ids.isNotEmpty()) {
                        @Suppress("DEPRECATION")
                        manager.notifyAppWidgetViewDataChanged(ids, R.id.task_widget_list)
                    }
                    refreshScheduleWidgets(context)
                }
        }
    }

    fun connectionChanged() {
        connectionChanges.update { it + 1 }
    }
}

class TaskListWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = TaskListWidgetFactory(applicationContext)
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

private data class WidgetTaskRow(
    val title: String,
    val details: String? = null,
    val note: WidgetNoteTarget? = null,
)

private class TaskListWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows = emptyList<WidgetTaskRow>()

    override fun onCreate() = Unit
    override fun onDestroy() {
        rows = emptyList()
    }

    override fun onDataSetChanged() {
        rows = try {
            runBlocking(Dispatchers.IO) {
                val sync = VaultSync.get(context)
                val connection = sync.settings.read() ?: return@runBlocking emptyList()
                val tasks = sync.repository.observeOverview(connection).first().tasks
                val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                    .withLocale(context.resources.configuration.locales[0])
                tasks.entries.sortedWith(compareByDescending { it.key.dailyNoteDate() }).flatMap { (path, list) ->
                    val noteName = path.substringAfterLast('/').removeSuffix(".md")
                    list.items.mapIndexed { index, task ->
                        val target = WidgetNoteTarget(connection.cursorScope, TaskLocation(path, index, task.sourceText))
                        val time = task.dueAt?.let(timeFormat::format)
                        val details = if (time == null) noteName else "$noteName · $time"
                        WidgetTaskRow(task.title, details, target)
                    }
                }
            }
        } catch (error: Exception) {
            Log.w("TaskListWidget", "Could not load tasks", error)
            listOf(WidgetTaskRow(context.getString(R.string.task_widget_load_error)))
        }
    }

    override fun getCount(): Int = rows.size
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
    override fun getLoadingView(): RemoteViews? = null

    override fun getViewAt(position: Int): RemoteViews? {
        val row = rows.getOrNull(position) ?: return null
        return RemoteViews(context.packageName, R.layout.task_list_widget_row).apply {
            setTextViewText(R.id.task_widget_row_title, row.title)
            setTextViewText(R.id.task_widget_row_details, row.details)
            setViewVisibility(R.id.task_widget_row_details, if (row.details == null) View.GONE else View.VISIBLE)
            setContentDescription(R.id.task_widget_row, listOfNotNull(row.title, row.details).joinToString("、"))
            val click = row.note?.let { Intent().putExtras(it.toBundle()) }
            setOnClickFillInIntent(R.id.task_widget_row, click)
        }
    }
}
