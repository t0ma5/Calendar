// The database, and all that is in it as lists for the screens
package calendar.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.database.sqlite.transaction
import calendar.app.R
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class Database(private val context: Context, name: String) : SQLiteOpenHelper(context, name, null, 3) {
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        // AUTOINCREMENT: a number is never used again, so "Undo" can't bring something back over another one
        db.execSQL("CREATE TABLE calendars (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, shown INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE, " +
                "calendar INTEGER NOT NULL REFERENCES calendars(id) ON DELETE CASCADE, name TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, " +
                "start TEXT NOT NULL, finish TEXT NOT NULL, all_day INTEGER NOT NULL, repeat TEXT NOT NULL, until TEXT, reminder TEXT NOT NULL, saved INTEGER NOT NULL, " +
                "every INTEGER NOT NULL DEFAULT 1, weekdays TEXT NOT NULL DEFAULT '', second TEXT NOT NULL DEFAULT 'NEVER')",
        )
        db.execSQL("CREATE INDEX events_calendar ON events(calendar)")
        db.execSQL("CREATE TABLE skipped (event INTEGER NOT NULL REFERENCES events(id) ON DELETE CASCADE, day TEXT NOT NULL, PRIMARY KEY (event, day)) WITHOUT ROWID")
        db.insertOrThrow("calendars", null, EventCalendar(0, context.getString(R.string.first_calendar), CalendarColors.first()).values())
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // Up to 0.1.6 there was only "every week"
        if (old < 2) {
            db.execSQL("ALTER TABLE events ADD COLUMN every INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE events ADD COLUMN weekdays TEXT NOT NULL DEFAULT ''")
        }
        // Up to 0.1.11 there was only one reminder
        if (old < 3) db.execSQL("ALTER TABLE events ADD COLUMN second TEXT NOT NULL DEFAULT 'NEVER'")
    }
}

// Middle tones, to be seen on the dark and on the light background
val CalendarColors = listOf(0xFF5B8DB8, 0xFFC85A54, 0xFF5C9460, 0xFFC77B30, 0xFF9673C0, 0xFF3F9490, 0xFFC4638F, 0xFF8A8A8A).map { it.toInt() }

private fun EventCalendar.values() = ContentValues().apply {
    if (id != 0L) put("id", id)
    put("name", name)
    put("color", color)
    put("shown", isShown)
}

private fun Event.values() = ContentValues().apply {
    if (id != 0L) put("id", id)
    put("uid", uid.ifEmpty { UUID.randomUUID().toString() })
    put("calendar", calendar)
    put("name", name)
    put("place", place)
    put("note", note)
    put("start", start.toString())
    put("finish", end.toString())
    put("all_day", allDay)
    put("repeat", repeat.name)
    put("until", until?.toString())
    put("reminder", reminder.name)
    put("saved", saved)
    put("every", every)
    put("weekdays", textOf(weekdays))
    put("second", second.name)
}

// An event from a file. calendar: the name of its calendar, null = the file doesn't say.
class FromFile(val event: Event, val calendar: String?, val color: Int?)

class Store(context: Context, name: String = "calendar.db") {
    private val database = Database(context, name)
    private val one = Mutex()

    // null: not read yet
    var calendars by mutableStateOf<List<EventCalendar>?>(null)
        private set
    var events by mutableStateOf<List<Event>>(emptyList())
        private set

    // The database can't be read
    var hasFailed by mutableStateOf(false)
        private set

    // After each change
    var onChange: () -> Unit = {}

    // Those of hidden calendars are left out
    val shown: List<Event>
        get() {
            val hidden = calendars.orEmpty().filterNot { it.isShown }.map { it.id }.toSet()
            return if (hidden.isEmpty()) events else events.filterNot { it.calendar in hidden }
        }

    fun event(id: Long) = events.firstOrNull { it.id == id }

    // All functions from here on are for the main thread. false: it can't be read.
    suspend fun ready(): Boolean {
        if (calendars != null) return true
        return one.withLock {
            if (calendars != null) return@withLock true
            try {
                read()
                hasFailed = false
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Calendar", "Can't read the database", e)
                hasFailed = true
                false
            }
        }
    }

    // New with id 0, otherwise it takes the place of the one that is there, or comes back after it was deleted
    suspend fun put(event: Event): Long = change { db ->
        // Its calendar may have been deleted meanwhile
        val home = if (has(db, event.calendar)) event.calendar else first(db)
        write(db, event.copy(calendar = home).tidy())
    }

    // One day of a repeating event becomes an event of its own. Returns its id.
    suspend fun split(whole: Event, day: LocalDate, new: Event): Long = change { db ->
        val home = if (has(db, new.calendar)) new.calendar else first(db)
        // Tells where it comes from, see "add". Taken if this day was split off before and came back.
        val uid = partUid(whole.uid, day).takeIf { number(db, "SELECT count(*) FROM events WHERE uid = ?", it) == 0L }.orEmpty()
        val id = write(db, new.copy(id = 0, uid = uid, calendar = home, repeat = Repeat.NEVER).tidy())
        val old = whole.copy(skipped = whole.skipped + day)
        if (old.hasAny) write(db, old) else db.delete("events", "id = ?", arrayOf("${old.id}"))
        id
    }

    // Leaves one day out. If it was the last one, the event is gone.
    suspend fun skip(event: Event, day: LocalDate) {
        val left = event.copy(skipped = event.skipped + day)
        if (left.hasAny) put(left) else delete(event.id)
    }

    suspend fun delete(id: Long) {
        change { it.delete("events", "id = ?", arrayOf("$id")) }
    }

    suspend fun put(calendar: EventCalendar): Long = change { db ->
        val values = calendar.values()
        if (calendar.id != 0L && db.update("calendars", values, "id = ?", arrayOf("${calendar.id}")) > 0) calendar.id
        else db.insertOrThrow("calendars", null, values)
    }

    // With all events in it. The last one stays.
    suspend fun deleteCalendar(id: Long) {
        change { db ->
            if (number(db, "SELECT count(*) FROM calendars") > 1) db.delete("calendars", "id = ?", arrayOf("$id"))
        }
    }

    // All or none. Events that are here already are left out. Returns how many are new.
    suspend fun add(found: List<FromFile>, home: Long): Int = change { db ->
        val byName = HashMap<String, Long>()
        db.rawQuery("SELECT id, name FROM calendars ORDER BY id", null).use { while (it.moveToNext()) byName.putIfAbsent(it.getString(1).lowercase(), it.getLong(0)) }
        val fallback = if (has(db, home)) home else first(db)
        val now = System.currentTimeMillis()
        // Days that are here as events of their own, by the event that they belong to
        val parts = HashMap<String, MutableSet<LocalDate>>()
        fun keep(uid: String) {
            val (whole, day) = partOf(uid) ?: return
            parts.getOrPut(whole) { HashSet() }.add(day)
        }
        db.rawQuery("SELECT uid FROM events", null).use { while (it.moveToNext()) keep(it.getString(0)) }
        var added = 0
        for (one in found) {
            if (number(db, "SELECT count(*) FROM events WHERE uid = ?", one.event.uid) > 0) continue
            val event = if (one.event.repeat == Repeat.NEVER) one.event else one.event.copy(skipped = one.event.skipped + parts[one.event.uid].orEmpty())
            if (!event.hasAny) continue
            val calendar = if (one.calendar == null) fallback else byName.getOrPut(one.calendar.lowercase()) {
                val color = one.color ?: CalendarColors[byName.size % CalendarColors.size]
                db.insertOrThrow("calendars", null, EventCalendar(0, one.calendar, color).values())
            }
            write(db, event.copy(id = 0, calendar = calendar, saved = now).tidy())
            keep(event.uid)
            added++
            // It takes the place of one day of an event that may be here already: that day must not be there twice
            partOf(one.event.uid)?.let { (whole, day) ->
                db.execSQL("INSERT OR IGNORE INTO skipped (event, day) SELECT id, ? FROM events WHERE uid = ? AND repeat <> 'NEVER'", arrayOf(day.toString(), whole))
            }
        }
        added
    }

    // A change that has begun is finished, also if the page that wanted it is gone
    private suspend fun <T> change(work: (SQLiteDatabase) -> T): T {
        val result = withContext(NonCancellable) {
            one.withLock {
                val result = withContext(Dispatchers.IO) { database.writableDatabase.transaction { work(this) } }
                read()
                result
            }
        }
        onChange()
        return result
    }

    private suspend fun read() {
        val (allCalendars, allEvents) = withContext(Dispatchers.IO) {
            val db = database.writableDatabase
            readCalendars(db) to readEvents(db)
        }
        events = allEvents
        calendars = allCalendars
    }

    private fun write(db: SQLiteDatabase, event: Event): Long {
        val values = event.values()
        val id = if (event.id != 0L && db.update("events", values, "id = ?", arrayOf("${event.id}")) > 0) event.id else db.insertOrThrow("events", null, values)
        db.delete("skipped", "event = ?", arrayOf("$id"))
        for (day in event.skipped) {
            db.insertOrThrow("skipped", null, ContentValues().apply {
                put("event", id)
                put("day", day.toString())
            })
        }
        return id
    }

    private fun has(db: SQLiteDatabase, calendar: Long) = number(db, "SELECT count(*) FROM calendars WHERE id = ?", "$calendar") > 0

    private fun first(db: SQLiteDatabase) = number(db, "SELECT min(id) FROM calendars")

    private fun number(db: SQLiteDatabase, query: String, vararg args: String): Long = db.rawQuery(query, args).use {
        it.moveToFirst()
        it.getLong(0)
    }

    private fun readCalendars(db: SQLiteDatabase): List<EventCalendar> =
        db.rawQuery("SELECT id, name, color, shown FROM calendars ORDER BY id", null).use { row ->
            buildList { while (row.moveToNext()) add(EventCalendar(row.getLong(0), row.getString(1), row.getInt(2), row.getInt(3) != 0)) }
        }

    private fun readEvents(db: SQLiteDatabase): List<Event> {
        val skipped = HashMap<Long, MutableSet<LocalDate>>()
        db.rawQuery("SELECT event, day FROM skipped", null).use { while (it.moveToNext()) skipped.getOrPut(it.getLong(0)) { HashSet() } += LocalDate.parse(it.getString(1)) }
        return db.rawQuery("SELECT id, uid, calendar, name, place, note, start, finish, all_day, repeat, until, reminder, saved, every, weekdays, second FROM events ORDER BY id", null).use { row ->
            buildList { while (row.moveToNext()) add(event(row, skipped)) }
        }
    }

    private fun event(row: Cursor, skipped: Map<Long, Set<LocalDate>>) = Event(
        id = row.getLong(0),
        uid = row.getString(1),
        calendar = row.getLong(2),
        name = row.getString(3),
        place = row.getString(4),
        note = row.getString(5),
        start = LocalDateTime.parse(row.getString(6)),
        end = LocalDateTime.parse(row.getString(7)),
        allDay = row.getInt(8) != 0,
        repeat = Repeat.valueOf(row.getString(9)),
        until = row.getString(10)?.let(LocalDate::parse),
        reminder = Reminder.valueOf(row.getString(11)),
        saved = row.getLong(12),
        every = row.getInt(13),
        weekdays = weekdaysOf(row.getString(14)),
        second = Reminder.valueOf(row.getString(15)),
        skipped = skipped[row.getLong(0)].orEmpty(),
    )
}
