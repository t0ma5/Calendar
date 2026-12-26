// Which page is open, and what all pages share: messages, files, questions
package calendar.app.ui

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import calendar.app.CalendarApp
import calendar.app.R
import calendar.app.data.BackupResult
import calendar.app.data.Event
import calendar.app.data.FirstDay
import calendar.app.data.Found
import calendar.app.data.ICS
import calendar.app.data.LastDay
import calendar.app.data.Reminder
import calendar.app.data.Words
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Kinds { MAIN, EVENT, CALENDARS, SETTINGS }

// EVENT: id 0 is a new one on this day, time null = at the next full hour
data class Page(val kind: Kinds, val id: Long = 0, val day: LocalDate? = null, val time: LocalTime? = null) {
    val key get() = "$kind $id $day $time"
}

private const val PARTS = 4

private val PagesSaver = listSaver<List<Page>, String>(
    { pages -> pages.flatMap { listOf(it.kind.name, it.id.toString(), it.day?.toString().orEmpty(), it.time?.toString().orEmpty()) } },
    { texts ->
        texts.chunked(PARTS).map { (kind, id, day, time) ->
            Page(Kinds.valueOf(kind), id.toLong(), day.ifEmpty { null }?.let { LocalDate.parse(it) }, time.ifEmpty { null }?.let { LocalTime.parse(it) })
        }
    },
)

// What the pages can ask for
class Hands(
    val app: CalendarApp,
    val messages: Messages,
    private val context: Context,
    val restore: () -> Unit,
    val saveFile: () -> Unit,
    val chooseBackupFolder: () -> Unit,
    // Android shows its question only until the user said no twice, after that nothing happens
    val askForNotifications: () -> Unit,
) {
    private fun start(intent: Intent, failed: String) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            messages.show(failed)
        } catch (_: SecurityException) {
            messages.show(failed)
        }
    }

    // In the browser. A phone without one at least tells the address.
    fun browse(address: String) = start(Intent(Intent.ACTION_VIEW, address.toUri()), context.getString(R.string.no_browser, address.removePrefix("https://")))

    fun openNotificationSettings() = start(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName), context.getString(R.string.no_app))

    // day: only this one of an event that repeats, null = all of it
    fun delete(event: Event, day: LocalDate?) {
        app.scope.launch {
            try {
                if (day == null) app.store.delete(event.id) else app.store.skip(event, day)
                app.reminders.hide(event.id)
                messages.show(context.getString(R.string.deleted), undo = { bringBack(event) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Calendar", "Not deleted", e)
                messages.show(context.getString(R.string.not_deleted))
            }
        }
    }

    // As it was, with the days that were left out before
    private fun bringBack(event: Event) {
        app.scope.launch {
            try {
                app.store.put(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Calendar", "Not brought back", e)
                messages.show(context.getString(R.string.not_saved))
            }
        }
    }
}

// Goes on when the page is left
fun backUp(app: CalendarApp, always: Boolean) {
    app.scope.launch {
        val text = when (app.backup.run(always)) {
            BackupResult.DONE -> R.string.backup_done
            BackupResult.EMPTY -> R.string.backup_empty
            BackupResult.FAILED -> R.string.backup_failed
        }
        app.files.news.trySend(app.getString(text))
    }
}

// Goes on by itself, once a minute while somebody can see it
@Composable
private fun rememberNow(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(life) {
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = LocalDateTime.now()
                delay(MINUTE - System.currentTimeMillis() % MINUTE)
            }
        }
    }
    return now
}

private const val MINUTE = 60_000L

// file: an .ics that another app opened. event: of a notification that was pressed.
@Composable
fun Screens(app: CalendarApp, file: Uri?, onFileTaken: () -> Unit, event: Page?, onEventTaken: () -> Unit) {
    val context = LocalContext.current
    val messages = rememberMessages()
    val now = rememberNow()
    var pages by rememberSaveable(stateSaver = PagesSaver) { mutableStateOf(listOf(Page(Kinds.MAIN))) }
    // The first page stays where it was when others are closed
    var day by rememberSaveable { mutableStateOf(now.toLocalDate()) }
    var isWeek by rememberSaveable { mutableStateOf(false) }

    val restorer = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) app.files.look(it) }
    val saver = rememberLauncherForActivityResult(CreateDocument(ICS)) { if (it != null) app.files.save(it) }
    val folders = rememberLauncherForActivityResult(OpenDocumentTree()) { folder ->
        if (folder != null) {
            app.backup.turnOn(folder)
            backUp(app, always = false)
        }
    }
    val asker = rememberLauncherForActivityResult(RequestPermission()) {}
    val life = LocalLifecycleOwner.current
    val hands = remember(messages) {
        fun <T> ActivityResultLauncher<T>.open(what: T) = try {
            launch(what)
        } catch (_: ActivityNotFoundException) {
            messages.show(context.getString(R.string.no_app))
        }
        Hands(
            app, messages, context,
            // Many file managers don't know what an .ics is
            restore = { restorer.open(arrayOf("*/*")) },
            saveFile = { saver.open("calendar-${LocalDate.now()}.ics") },
            chooseBackupFolder = { folders.open(null) },
            askForNotifications = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !app.reminders.canShow) asker.open(POST_NOTIFICATIONS) },
        )
    }

    LaunchedEffect(Unit) { app.store.ready() }
    // Only while somebody can see it
    LaunchedEffect(messages, life) {
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val text = app.files.news.receive()
                try {
                    messages.undoOver()
                } catch (e: CancellationException) {
                    app.files.news.trySend(text)
                    throw e
                }
                messages.show(text)
            }
        }
    }
    LaunchedEffect(file) {
        if (file != null) {
            app.files.look(file)
            onFileTaken()
        }
    }
    LaunchedEffect(event) {
        if (event != null) {
            // On top: what is being typed on the page below stays
            pages = pages.filterNot { it == event } + event
            onEventTaken()
        }
    }

    fun close() {
        if (pages.size > 1) pages = pages.dropLast(1)
    }

    val holder = rememberSaveableStateHolder()
    // Forgets what was typed and where a page was when it is closed
    var before by remember { mutableStateOf(pages) }
    LaunchedEffect(pages) {
        for (gone in before - pages.toSet()) holder.removeState(gone.key)
        before = pages
    }

    val resources = LocalResources.current
    val words = remember(resources, now.toLocalDate()) { Words(resources, now.toLocalDate()) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val page = pages.last()
        holder.SaveableStateProvider(page.key) {
            when (page.kind) {
                Kinds.MAIN -> MainPage(hands, words, now, day, { day = it.coerceIn(FirstDay, LastDay) }, isWeek, { isWeek = it }) { pages = pages + it }
                Kinds.EVENT -> EventPage(hands, words, page, ::close) {
                    day = it.coerceIn(FirstDay, LastDay)
                    // Saving can take a moment, and another page may be on top by now
                    pages = pages.filterNot { one -> one == page }
                }
                Kinds.CALENDARS -> CalendarsPage(hands, ::close)
                Kinds.SETTINGS -> SettingsPage(hands, words, ::close)
            }
        }
        app.files.found?.let { found -> RestoreQuestion(found, { app.files.found = null }) {
                app.files.restore(found)
                if (found.new.any { it.event.reminder != Reminder.NEVER }) hands.askForNotifications()
            }
        }
        MessageBar(messages, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun RestoreQuestion(found: Found, onCancel: () -> Unit, onRestore: () -> Unit) {
    val file = found.file
    val text = listOf(
        R.plurals.restore_known to found.known,
        R.plurals.restore_once to file.once,
        R.plurals.restore_reminders to file.reminders,
        R.plurals.restore_others to file.others,
        R.plurals.restore_broken to file.broken,
    ).filter { it.second > 0 }.map { (id, count) -> pluralStringResource(id, count, count) }.joinToString("\n\n")
    Question(pluralStringResource(R.plurals.restore_title, found.new.size, found.new.size), text.ifEmpty { null }, stringResource(R.string.restore), onCancel, onRestore)
}
