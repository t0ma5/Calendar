// One alarm for the next reminder, and the notifications
package calendar.app.data

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import calendar.app.MainActivity
import calendar.app.R
import calendar.app.ReminderReceiver
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val REMINDERS = "reminders"

class Reminders(private val context: Context, private val store: Store, private val settings: Settings) {
    private val manager = NotificationManagerCompat.from(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val one = Mutex()

    init {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(REMINDERS, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    // false: the user, or Android, doesn't want them
    val canShow: Boolean
        get() = manager.areNotificationsEnabled() && manager.getNotificationChannel(REMINDERS)?.importance != NotificationManager.IMPORTANCE_NONE

    // Shows what is due, then sets the alarm for the next one. After an alarm, after each change of an event, when the
    // phone or the app starts, and when the clock was changed.
    suspend fun check() = one.withLock {
        if (!store.ready()) return@withLock
        val events = store.events
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        // 0: the very first time. Later than now: the clock was set back.
        val last = settings.remindedUntil.let { if (it == 0L || it > now) now else it }
        val (due, next) = withContext(Dispatchers.Default) { dueRings(events, last, now, zone) to nextRing(events, now, zone) }
        // Read only now: "In 10 minutes" may have been pressed meanwhile
        val (again, waiting) = laterOf(settings.later).partition { it.isDue(now) }
        // If the second reminder rings now, it must not ring once more in a moment. Its button can put it off again.
        val still = waiting.filter { one -> one.ring(events, now, zone) != null && due.none { it.occurrence.event.id == one.event && it.occurrence.day == one.day } }
        // First: whatever goes wrong with one of them, the next ones must still ring
        setAlarm((still.map { it.at } + listOfNotNull(next?.at)).minOrNull())
        for (one in (due.map { it.occurrence } + again.mapNotNull { it.ring(events, now, zone) }).distinct()) {
            try {
                show(one)
            } catch (e: RuntimeException) {
                Log.e("Calendar", "Reminder not shown", e)
            }
        }
        settings.later = textOf(still)
        settings.remindedUntil = now
    }

    // The button in the notification
    suspend fun remindAgain(event: Long, day: LocalDate) {
        hide(event)
        settings.later = textOf(laterOf(settings.later).filterNot { it.event == event } + Later(event, day, System.currentTimeMillis() + LATER))
        check()
    }

    // The event was changed: what was put off belongs to how it was before
    fun forget(event: Long) {
        hide(event)
        settings.later = textOf(laterOf(settings.later).filterNot { it.event == event })
    }

    private fun setAlarm(at: Long?) {
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.RING), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarms.cancel(intent)
            return
        }
        try {
            // On Android 12 the user can take the right to exact alarms away
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
                return
            }
        } catch (_: SecurityException) {
            // Taken away just now
        }
        // A few minutes late is better than not at all
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    @SuppressLint("MissingPermission")
    private fun show(one: Occurrence) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val event = one.event
        val again = about(one, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.AGAIN))
        val words = Words(context.resources, LocalDate.now())
        val text = listOf(words.moment(one), event.place).filter { it.isNotEmpty() }.joinToString(" · ")
        val base = NotificationCompat.Builder(context, REMINDERS).setSmallIcon(R.drawable.ic_notification)
        val notification = NotificationCompat.Builder(context, REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(words.name(event))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setWhen(one.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            .setAutoCancel(true)
            .setContentIntent(open(context, one))
            .addAction(0, context.getString(R.string.remind_again), PendingIntent.getBroadcast(context, 0, again, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            // On the lock screen, if Android is set to hide what is in it
            .setPublicVersion(base.setContentTitle(context.getString(R.string.reminder)).build())
            .build()
        manager.notify("${event.id}", 0, notification)
    }

    // The event was opened or deleted
    fun hide(event: Long) = manager.cancel("$event", 0)
}

private fun about(one: Occurrence, intent: Intent) = intent
    // Without it Android would think that those of two events are the same
    .setData(Uri.fromParts("event", "${one.event.id}/${one.day}", null))
    .putExtra(MainActivity.EVENT, one.event.id)
    .putExtra(MainActivity.DAY, one.day.toString())

// Opens the page of an event, from a notification or the widget
fun open(context: Context, one: Occurrence): PendingIntent = PendingIntent.getActivity(
    context, 0,
    about(one, Intent(context, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)
