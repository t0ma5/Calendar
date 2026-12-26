package calendar.app

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import calendar.app.ui.AppTheme
import calendar.app.ui.Kinds
import calendar.app.ui.Page
import calendar.app.ui.Screens
import java.time.LocalDate
import java.time.format.DateTimeParseException

class MainActivity : ComponentActivity() {
    private val app get() = application as CalendarApp

    // An .ics that another app opened or shared
    private var file by mutableStateOf<Uri?>(null)

    // The event of a notification that was pressed
    private var event by mutableStateOf<Page?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setLook(app.settings.light)
        if (savedInstanceState == null) read(intent)
        setContent {
            LaunchedEffect(app.settings.light) { setLook(app.settings.light) }
            AppTheme(app.settings.light) { Screens(app, file, { file = null }, event, { event = null }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent) {
        // Opened again from the list of recent apps: that was done before
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val id = intent.getLongExtra(EVENT, 0)
        if (id != 0L) {
            try {
                event = Page(Kinds.EVENT, id, LocalDate.parse(intent.getStringExtra(DAY).orEmpty()))
            } catch (_: DateTimeParseException) {
                // Not from this app
            }
            return
        }
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Not a path: another app could point to files that only this app may read
        if (uri?.scheme == ContentResolver.SCHEME_CONTENT) file = uri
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
    }
}
