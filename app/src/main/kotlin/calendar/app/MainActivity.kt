package calendar.app

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import calendar.app.data.given
import calendar.app.ui.AppTheme
import calendar.app.ui.Kinds
import calendar.app.ui.Page
import calendar.app.ui.Screens
import calendar.app.ui.Wanted
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

class MainActivity : ComponentActivity() {
    private val app get() = application as CalendarApp

    // An .ics that another app opened or shared
    private var file by mutableStateOf<Uri?>(null)

    // The page that a notification, the widget or another app asks for
    private var wanted by mutableStateOf<Wanted?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setLook(app.settings.light)
        if (savedInstanceState == null) read(intent)
        setContent {
            LaunchedEffect(app.settings.light) {
                setLook(app.settings.light)
                app.drawWidget()
            }
            AppTheme(app.settings.light) { Screens(app, file, { file = null }, wanted, { wanted = null }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    // Other apps can send anything, also what Android itself fails to read
    private fun read(intent: Intent) = try {
        look(intent)
    } catch (e: RuntimeException) {
        Log.w("Calendar", "Can't read what the other app sent", e)
        Unit
    }

    private fun look(intent: Intent) {
        // Opened again from the list of recent apps: that was done before
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val id = intent.getLongExtra(EVENT, 0)
        if (id != 0L) {
            try {
                wanted = Wanted(Page(Kinds.SHOW, id, LocalDate.parse(intent.getStringExtra(DAY).orEmpty())))
            } catch (_: DateTimeParseException) {
                // Not from this app
            }
            return
        }
        when (intent.action) {
            NEW -> {
                wanted = Wanted(Page(Kinds.EVENT, day = LocalDate.now()))
                return
            }
            Intent.ACTION_INSERT, Intent.ACTION_EDIT -> {
                take(intent)
                return
            }
        }
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Not a path: another app could point to files that only this app may read
        if (uri?.scheme == ContentResolver.SCHEME_CONTENT) file = uri
    }

    // "Add to calendar" in another app. Nothing in there can be trusted, so it only fills in the page.
    private fun take(intent: Intent) {
        fun text(name: String) = intent.extras?.getCharSequence(name)?.toString().orEmpty()
        fun time(name: String) = intent.getLongExtra(name, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        val new = try {
            given(
                text(Events.TITLE), text(Events.EVENT_LOCATION), text(Events.DESCRIPTION),
                time(CalendarContract.EXTRA_EVENT_BEGIN_TIME), time(CalendarContract.EXTRA_EVENT_END_TIME), intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false),
                text(Events.RRULE), LocalDateTime.now(), ZoneId.systemDefault(),
            )
        } catch (e: RuntimeException) {
            Log.w("Calendar", "Can't read what the other app sent", e)
            wanted = Wanted(Page(Kinds.EVENT, day = LocalDate.now()))
            return
        }
        // Each one is a page of its own, also if the one before is still open
        wanted = Wanted(Page(Kinds.EVENT, day = new.event.start.toLocalDate(), given = System.nanoTime()), new.event)
        if (new.isOnce) app.files.news.trySend(resources.getQuantityString(R.plurals.restore_once, 1, 1))
    }

    // The bars of Android, and what is seen before the first picture
    private fun setLook(light: Boolean) {
        val transparent = Color.TRANSPARENT
        val style = if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent)
        enableEdgeToEdge(style, style)
        window.setBackgroundDrawableResource(if (light) R.color.background_light else R.color.background)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            // Android remembers it for the next start
            splashScreen.setSplashScreenTheme(if (light) R.style.Theme_Calendar_Light else R.style.Theme_Calendar)
        } catch (e: RuntimeException) {
            // Only a color for a moment: nothing that may stop the app
            Log.w("Calendar", "No start color", e)
        }
    }

    companion object {
        const val EVENT = "event"
        const val DAY = "day"

        // The plus of the widget, and "New event" when the icon of the app is held
        const val NEW = "calendar.app.NEW"

        // Opens the app as it is, with what is just being typed
        fun intent(context: Context, action: String): Intent = Intent(action).setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
