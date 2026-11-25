package com.example.task_app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

internal const val ACTION_ADD_WIDGET_EVENT = "com.example.task_app.action.ADD_WIDGET_EVENT"

private val monthFormat = DateTimeFormatter.ofPattern("M月", Locale.JAPANESE)
private val weekdayFormat = DateTimeFormatter.ofPattern("E", Locale.JAPANESE)
private val dateFormat = DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPANESE)

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> refreshScheduleWidgets(context)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        updateScheduleWidgets(context, manager, appWidgetIds)
    }
}

internal fun refreshScheduleWidgets(context: Context) {
    val manager = AppWidgetManager.getInstance(context)
    updateScheduleWidgets(context, manager, manager.getAppWidgetIds(ComponentName(context, ScheduleWidgetProvider::class.java)))
}

@Suppress("DEPRECATION")
private fun updateScheduleWidgets(context: Context, manager: AppWidgetManager, ids: IntArray) {
    if (ids.isEmpty()) return
    val openApp = PendingIntent.getActivity(
        context, 0, Intent.makeMainActivity(ComponentName(context, MainActivity::class.java)),
        PendingIntent.FLAG_IMMUTABLE,
    )
    val addEvent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).apply {
            action = ACTION_ADD_WIDGET_EVENT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_IMMUTABLE,
    )
    val views = RemoteViews(context.packageName, R.layout.schedule_widget).apply {
        setTextViewText(R.id.schedule_widget_month, LocalDate.now().format(monthFormat))
        setOnClickPendingIntent(R.id.schedule_widget_month, openApp)
        setOnClickPendingIntent(R.id.schedule_widget_add, addEvent)
        setRemoteAdapter(R.id.schedule_widget_list, Intent(context, ScheduleWidgetService::class.java))
        setPendingIntentTemplate(R.id.schedule_widget_list, widgetOpenNotePendingIntent(context))
    }
    manager.updateAppWidget(ids, views)
    manager.notifyAppWidgetViewDataChanged(ids, R.id.schedule_widget_list)
}

class ScheduleWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = ScheduleWidgetFactory(applicationContext)
}

internal data class ScheduleWidgetRow(
    val date: LocalDate,
    val event: DayTimelineEntry? = null,
    val showDate: Boolean = true,
)

internal fun scheduleWidgetRows(notes: List<DailyNoteBody>, today: LocalDate): List<ScheduleWidgetRow> {
    val days = sortedMapOf(today to mutableListOf<DayTimelineEntry>())
    for (note in notes) {
        val date = note.path.dailyNoteDate()?.takeUnless { it < today } ?: continue
        val events = note.toTimelineEvents()
        if (events.isNotEmpty()) days.getOrPut(date) { mutableListOf() }.addAll(events)
    }
    return buildList {
        for ((date, events) in days) {
            if (events.isEmpty()) {
                add(ScheduleWidgetRow(date))
                continue
            }
            events.sortBy { it.start }
            events.forEachIndexed { index, event -> add(ScheduleWidgetRow(date, event, showDate = index == 0)) }
        }
    }
}

private data class ScheduleWidgetData(
    val today: LocalDate = LocalDate.now(),
    val scope: String = "",
    val rows: List<ScheduleWidgetRow> = emptyList(),
    val message: Int = R.string.schedule_widget_empty_day,
)

private class ScheduleWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var data = ScheduleWidgetData()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        val today = LocalDate.now()
        data = try {
            runBlocking(Dispatchers.IO) {
                val sync = VaultSync.get(context)
                val connection = sync.settings.read() ?: return@runBlocking ScheduleWidgetData(
                    today = today, rows = listOf(ScheduleWidgetRow(today)),
                    message = R.string.schedule_widget_not_connected,
                )
                ScheduleWidgetData(
                    today, connection.cursorScope,
                    scheduleWidgetRows(sync.repository.upcomingEventNotes(connection, today), today),
                )
            }
        } catch (error: Exception) {
            Log.w("ScheduleWidget", "Could not load events", error)
            ScheduleWidgetData(
                today = today, rows = listOf(ScheduleWidgetRow(today)), message = R.string.schedule_widget_load_error,
            )
        }
    }

    override fun onDestroy() {
        data = ScheduleWidgetData()
    }

    override fun getCount(): Int = data.rows.size
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
    override fun getLoadingView(): RemoteViews? = null

    override fun getViewAt(position: Int): RemoteViews? {
        val snapshot = data
        val row = snapshot.rows.getOrNull(position) ?: return null
        val event = row.event
        val title = event?.title ?: context.getString(snapshot.message)
        val time = event?.start?.let { start ->
            val startLabel = start.format(timeFormat)
            val endLabel = event.end?.format(timeFormat)
            if (endLabel == null) startLabel
            else context.getString(R.string.schedule_widget_time_range, startLabel, endLabel)
        }
        val date = row.date
        val today = date == snapshot.today
        val dayLabel = if (date.month == snapshot.today.month && date.year == snapshot.today.year) {
            date.dayOfMonth.toString()
        } else {
            "${date.monthValue}/${date.dayOfMonth}"
        }
        return RemoteViews(context.packageName, R.layout.schedule_widget_row).apply {
            setViewVisibility(R.id.schedule_widget_date, if (row.showDate) View.VISIBLE else View.INVISIBLE)
            val dateLabel = "${date.format(weekdayFormat)}\n$dayLabel"
            val dateView = if (today) R.id.schedule_widget_today_label else R.id.schedule_widget_date_label
            setTextViewText(dateView, dateLabel)
            setViewVisibility(R.id.schedule_widget_today_label, if (today) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.schedule_widget_date_label, if (today) View.GONE else View.VISIBLE)
            val empty = event == null
            val titleView = if (empty) R.id.schedule_widget_empty_title else R.id.schedule_widget_row_title
            setTextViewText(titleView, title)
            setViewVisibility(R.id.schedule_widget_empty_title, if (empty) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.schedule_widget_row_title, if (empty) View.GONE else View.VISIBLE)
            setTextViewText(R.id.schedule_widget_row_time, time)
            setViewVisibility(R.id.schedule_widget_row_time, if (time == null) View.GONE else View.VISIBLE)
            setContentDescription(
                R.id.schedule_widget_row,
                listOfNotNull(date.format(dateFormat), title, time).joinToString("、"),
            )
            val card = if (empty) R.drawable.schedule_widget_empty_card else R.drawable.schedule_widget_card
            val click = event?.let { Intent().putExtras(WidgetNoteTarget(snapshot.scope, it.location).toBundle()) }
            setInt(R.id.schedule_widget_row_card, "setBackgroundResource", card)
            setOnClickFillInIntent(R.id.schedule_widget_row, click)
        }
    }
}
