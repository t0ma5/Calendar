// Back up into a file and restore from one
package calendar.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import calendar.app.R
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val ICS = "text/calendar"

private const val KEEP_SHARED = 24 * 60 * 60 * 1000L

// What is in a file. new: the events that aren't here yet. known: how many are.
class Found(val new: List<FromFile>, val known: Int, val file: IcsFile)

class Files(private val context: Context, private val scope: CoroutineScope, private val store: Store, private val settings: Settings) {
    // Waits for "Restore" or "Cancel"
    var found by mutableStateOf<Found?>(null)

    // Messages for the screen, also if the page that began it is gone
    val news = Channel<String>(Channel.UNLIMITED)
    private var isBusy = false

    fun look(uri: Uri) = job(R.string.cant_read_file) {
        if (!store.ready()) throw IOException("No database")
        val file = withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("No file")
            input.bufferedReader().use { readIcs(it.lineSequence(), ZoneId.systemDefault()) }
        }
        val known = store.events.map { it.uid }.toSet()
        val new = file.events.filterNot { it.event.uid in known }
        when {
            new.isNotEmpty() -> found = Found(new, file.events.size - new.size, file)
            file.events.isEmpty() && file.broken > 0 -> news.trySend(context.getString(R.string.cant_read_file))
            file.events.isEmpty() -> news.trySend(context.getString(R.string.no_events_in_file))
            file.broken > 0 -> news.trySend(plural(R.plurals.all_known_but, file.broken))
            else -> news.trySend(context.getString(R.string.all_known))
        }
    }

    fun restore(what: Found) {
        found = null
        job(R.string.restore_failed) {
            val count = store.add(what.new, settings.lastCalendar)
            news.trySend(plural(R.plurals.restored, count))
        }
    }

    fun save(uri: Uri) = job(R.string.save_failed) {
        // "wt": a file that is replaced can be longer than the new one
        val count = withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't write")
            out.use { write(it) }
        }
        news.trySend(plural(R.plurals.saved, count))
    }

    // Returns how many events it wrote
    suspend fun write(out: OutputStream): Int {
        val (events, calendars) = withContext(Dispatchers.Main.immediate) {
            if (!store.ready()) throw IOException("No database")
            store.events to store.calendars.orEmpty()
        }
        withContext(Dispatchers.IO) {
            val writer = out.bufferedWriter()
            writeIcs(writer, events, calendars)
            writer.flush()
        }
        return events.size
    }

    private val sharing = File(context.cacheDir, "shared")

    // What was shared is deleted after a day, as it can take a while until the other app has read it
    suspend fun clean() = withContext(Dispatchers.IO) {
        for (old in sharing.listFiles().orEmpty()) if (old.lastModified() < System.currentTimeMillis() - KEEP_SHARED) old.deleteRecursively()
    }

    // One event as a file that another app may read
    suspend fun toShare(event: Event): Uri = withContext(Dispatchers.IO) {
        // A folder for each, as two events can have the same name
        val folder = File(sharing, "${System.currentTimeMillis()}")
        if (!folder.mkdirs()) throw IOException("No folder")
        val file = File(folder, fileName(event.name))
        file.bufferedWriter().use { writeIcs(it, listOf(event), emptyList()) }
        FileProvider.getUriForFile(context, context.packageName + ".files", file)
    }

    private fun job(failed: Int, work: suspend () -> Unit) {
        if (isBusy) {
            news.trySend(context.getString(R.string.busy))
            return
        }
        isBusy = true
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Calendar", "File", e)
                news.trySend(context.getString(failed))
            } finally {
                isBusy = false
            }
        }
    }

    private fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)
}
