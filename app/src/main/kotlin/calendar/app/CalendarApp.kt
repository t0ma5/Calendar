package calendar.app

import android.app.Application
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import calendar.app.data.Backup
import calendar.app.data.Files
import calendar.app.data.Reminders
import calendar.app.data.Settings
import calendar.app.data.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        store = Store(this)
        reminders = Reminders(this, store, settings)
        files = Files(this, scope, store, settings)
        backup = Backup(this, settings, files)
        store.onChange = ::remind
        // Also here: Android forgets the alarm when the app is stopped in the settings
        remind()
        backup.plan()
    }

    fun remind() {
        scope.launch { checkReminders() }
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

// The alarm, and what makes a new one necessary: a restart, an update of the app, another time
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as CalendarApp
        // Android lets the app work until this is finished
        val pending = goAsync()
        app.scope.launch {
            try {
                app.checkReminders()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val RING = "calendar.app.RING"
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
