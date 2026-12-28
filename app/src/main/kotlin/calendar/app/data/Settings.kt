package calendar.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

// Kept on disk; the screens that read a value are drawn again when it changes
class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var light by Saved(store, "light", false)

    // 1 = Monday to 7 = Sunday, 0 = as in the country of the phone
    var weekStart by Saved(store, "weekStart", 0L)
    val firstDay: DayOfWeek get() = if (weekStart in 1..7) DayOfWeek.of(weekStart.toInt()) else WeekFields.of(Locale.getDefault()).firstDayOfWeek

    // For new events
    private var reminderName by Saved(store, "reminder", Reminder.NEVER.name)
    var reminder: Reminder
        get() = Reminder.entries.firstOrNull { it.name == reminderName } ?: Reminder.NEVER
        set(value) {
            reminderName = value.name
        }

    // For new events of a whole day. Until one is chosen: what fits best to the other one.
    private var allDayReminderName by Saved(store, "allDayReminder", "")
    var allDayReminder: Reminder
        get() = (Reminder.entries.firstOrNull { it.name == allDayReminderName } ?: reminder).fitting(true)
        set(value) {
            allDayReminderName = value.name
        }

    fun usualReminder(allDay: Boolean) = if (allDay) allDayReminder else reminder

    // The calendar of the last new event
    var lastCalendar by Saved(store, "lastCalendar", 0L)

    // Up to this moment all reminders have rung, in milliseconds
    var remindedUntil by Saved(store, "remindedUntil", 0L)

    // Reminders that come again in some minutes, see "Later"
    var later by Saved(store, "later", "")

    // The folder for the automatic backup, empty = off
    var backupFolder by Saved(store, "backupFolder", "")
    var backupTime by Saved(store, "backupTime", 0L)

    // What was in the last file, to see whether something changed
    var backupHash by Saved(store, "backupHash", "")
    var backupFile by Saved(store, "backupFile", "")
    var backupName by Saved(store, "backupName", "")
    var backupFailed by Saved(store, "backupFailed", false)
}

class Saved<T : Any>(private val store: SharedPreferences, private val name: String, default: T) : ReadWriteProperty<Any?, T> {
    private var value by mutableStateOf(read(default))

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
        store.edit {
            when (value) {
                is Boolean -> putBoolean(name, value)
                is Long -> putLong(name, value)
                is String -> putString(name, value)
                else -> error("Can't save $name")
            }
        }
    }

    // A value of another type can only come from another version of the app: it counts as missing
    @Suppress("UNCHECKED_CAST")
    private fun read(default: T): T = try {
        when (default) {
            is Boolean -> store.getBoolean(name, default)
            is Long -> store.getLong(name, default)
            is String -> store.getString(name, default)
            else -> error("Can't read $name")
        } as T
    } catch (_: ClassCastException) {
        default
    }
}
