// The widget for the home screen: what comes next
package calendar.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import calendar.app.data.EventCalendar
import calendar.app.data.Occurrence
import calendar.app.data.Settings
import calendar.app.data.Store
import calendar.app.data.Words
import calendar.app.data.nextChange
import calendar.app.data.open
import calendar.app.data.upcoming
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// More don't fit on any phone
private const val MOST_ROWS = 12

// In dp, as in res/layout/widget.xml and widget_row.xml. The texts grow with the font size of the phone.
private const val HEAD = 60
private const val ROW = 13
private const val ROW_TEXT = 38

private const val MINUTE = 60 * 1000L
private const val TEN_MINUTES = 10 * MINUTE

// The colors of ui/Theme.kt
private class Look(light: Boolean) {
    val back = if (light) 0xFFFAFAFA.toInt() else 0xFF111111.toInt()
    val text = if (light) 0xFF1A1A1A.toInt() else 0xFFE6E6E6.toInt()
    val quiet = if (light) 0xFF6B6B6B.toInt() else 0xFF8C8C8C.toInt()
    val line = if (light) 0xFFDCDCDC.toInt() else 0xFF2C2C2C.toInt()
}

class Widget(private val context: Context, private val store: Store, private val settings: Settings) {
    // null: a device without a home screen
    private val manager: AppWidgetManager? = context.getSystemService(AppWidgetManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val one = Mutex()

    // After each change of an event, when something is over, at midnight, and when the clock or the look was changed
    suspend fun draw() = one.withLock {
        val ids = manager?.getAppWidgetIds(ComponentName(context, WidgetProvider::class.java)) ?: IntArray(0)
        if (manager == null || ids.isEmpty()) {
            setAlarm(null)
            return@withLock
        }
        if (!store.ready()) return@withLock
        val now = LocalDateTime.now()
        val events = store.shown
        val next = withContext(Dispatchers.Default) { upcoming(events, now, MOST_ROWS) }
        setAlarm(nextChange(next, now))
        for (id in ids) manager.updateAppWidget(id, views(next.take(rows(manager.getAppWidgetOptions(id))), now.toLocalDate()))
    }

    // How many fit. Upright a widget has the greatest height Android tells, sideways the least.
    private fun rows(options: Bundle): Int {
        val isSideways = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val height = options.getInt(if (isSideways) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (height == 0) return MOST_ROWS
        return ((height - HEAD) / (ROW + ROW_TEXT * context.resources.configuration.fontScale)).toInt().coerceIn(1, MOST_ROWS)
    }

    fun views(next: List<Occurrence>, today: LocalDate): RemoteViews {
        val look = Look(settings.light)
        val words = Words(context.resources, today)
        val calendars = store.calendars.orEmpty().associateBy { it.id }
        val views = RemoteViews(context.packageName, R.layout.widget)
        views.setInt(R.id.widget, "setBackgroundColor", look.back)
        val day = words.fullDay(today)
        views.setTextViewText(R.id.widget_day, day.uppercase())
        // A screen reader may spell out capitals
        views.setContentDescription(R.id.widget_day, day)
        views.setTextColor(R.id.widget_day, look.text)
        views.setInt(R.id.widget_new, "setColorFilter", look.text)
        views.setTextColor(R.id.widget_empty, look.quiet)
        views.setViewVisibility(R.id.widget_empty, if (next.isEmpty()) View.VISIBLE else View.GONE)
        views.setOnClickPendingIntent(R.id.widget, start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)))
        views.setOnClickPendingIntent(R.id.widget_new, start(MainActivity.intent(context, MainActivity.NEW)))
        views.removeAllViews(R.id.widget_rows)
        for (one in next) views.addView(R.id.widget_rows, row(one, words, look, calendars[one.event.calendar]))
        return views
    }

    private fun row(one: Occurrence, words: Words, look: Look, calendar: EventCalendar?): RemoteViews {
        val row = RemoteViews(context.packageName, R.layout.widget_row)
        row.setInt(R.id.widget_line, "setBackgroundColor", look.line)
        row.setInt(R.id.widget_square, "setBackgroundColor", calendar?.color ?: look.quiet)
        row.setTextViewText(R.id.widget_name, words.name(one.event))
        row.setTextColor(R.id.widget_name, look.text)
        row.setTextViewText(R.id.widget_time, words.moment(one))
        row.setTextColor(R.id.widget_time, look.quiet)
        row.setOnClickPendingIntent(R.id.widget_row, open(context, one))
        return row
    }

    private fun start(intent: Intent) = PendingIntent.getActivity(
        context, 0, intent.setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    // It doesn't wake the phone: nobody sees the widget then
    private fun setAlarm(at: LocalDateTime?) {
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.DRAW), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarms.cancel(intent)
            return
        }
        // When the clocks go back an hour comes twice, and this could be the first one, which is over
        val moment = maxOf(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), System.currentTimeMillis() + MINUTE)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExact(AlarmManager.RTC, moment, intent)
                return
            }
        } catch (_: SecurityException) {
            // Taken away just now
        }
        alarms.setWindow(AlarmManager.RTC, moment, TEN_MINUTES, intent)
    }
}

// Android asks for the widget: it is new, has another size, or the phone was started
class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context)

    // The last one was removed: no alarm any more
    override fun onDisabled(context: Context) = draw(context)

    private fun draw(context: Context) {
        val app = context.applicationContext as CalendarApp
        val pending = goAsync()
        app.scope.launch {
            try {
                app.drawWidget()
            } finally {
                pending?.finish()
            }
        }
    }
}
