package calendar.app

import android.app.Application
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import calendar.app.data.Backup
import calendar.app.data.Files
import calendar.app.data.Reminders
import calendar.app.data.Settings
import calendar.app.data.Store
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CalendarApp : Application() {
    // Work that goes on when a screen is left or the phone is rotated
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var settings: Settings
        private set
    lateinit var store: Store
        private set
    lateinit var reminders: Reminders
        private set
    lateinit var files: Files
        private set
    lateinit var backup: Backup
        private set
    lateinit var widget: Widget
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        store = Store(this)
        reminders = Reminders(this, store, settings)
        files = Files(this, scope, store, settings)
        backup = Backup(this, settings, files)
        widget = Widget(this, store, settings)
        store.onChange = ::refresh
        // Also here: Android forgets the alarm when the app is stopped in the settings
        refresh()
        backup.plan()
        scope.launch { files.clean() }
        scope.launch { withContext(Dispatchers.IO) { addShortcut() } }
    }

    // "New event" when the icon of the app is held. Not in a file of the app: Android opens those with an empty app, and
    // what is just being typed would be lost.
    private fun addShortcut() {
        try {
            val new = ShortcutInfo.Builder(this, "new").setShortLabel(getString(R.string.new_event)).setIcon(Icon.createWithResource(this, R.drawable.ic_shortcut_new))
                .setIntent(MainActivity.intent(this, MainActivity.NEW)).build()
            getSystemService(ShortcutManager::class.java)?.dynamicShortcuts = listOf(new)
        } catch (e: RuntimeException) {
            // The app works without it
            Log.w("Calendar", "No shortcut", e)
        }
    }

    private fun refresh() {
        scope.launch {
            checkReminders()
            drawWidget()
        }
    }

    // Nor must the widget
    suspend fun drawWidget() = try {
        widget.draw()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("Calendar", "Widget", e)
    }

    // A reminder that goes wrong must not stop the app
    suspend fun checkReminders() = try {
        reminders.check()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("Calendar", "Reminders", e)
    }
}

// The alarms, "In 10 minutes" in a notification, and what makes new alarms necessary: a restart, an update of the app, another time
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as CalendarApp
        // Android lets the app work until this is finished
        val pending = goAsync()
        app.scope.launch {
            try {
                if (intent.action == AGAIN) again(app, intent) else app.checkReminders()
                app.drawWidget()
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun again(app: CalendarApp, intent: Intent) {
        try {
            app.reminders.remindAgain(intent.getLongExtra(MainActivity.EVENT, 0), LocalDate.parse(intent.getStringExtra(MainActivity.DAY).orEmpty()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: DateTimeParseException) {
            // Not from this app
        } catch (e: Exception) {
            Log.e("Calendar", "Reminders", e)
        }
    }

    companion object {
        const val RING = "calendar.app.RING"
        const val AGAIN = "calendar.app.AGAIN"

        // Only the widget has to be drawn again
        const val DRAW = "calendar.app.DRAW"
    }
}

// Android starts this once a day
class BackupJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as CalendarApp
        job = app.scope.launch {
            app.backup.run()
            jobFinished(params, false)
        }
        return true
    }

    // Android needs the phone for something else: try again later
    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }
}
