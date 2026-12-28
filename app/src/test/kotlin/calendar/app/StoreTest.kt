package calendar.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.FromFile
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import calendar.app.data.Store
import calendar.app.data.laterOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// The database, the alarm and files, without a screen
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StoreTest {
    private val app get() = ApplicationProvider.getApplicationContext<CalendarApp>()
    private val store get() = app.store
    private val start = LocalDateTime.of(2027, 1, 4, 10, 0)

    // The work comes back to the main thread, which is this one: it must get its turn
    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) fail("Too long: $what")
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun <T> run(work: suspend () -> T): T {
        val job = app.scope.async { work() }
        waitFor("work") { job.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return job.getCompleted()
    }

    private fun event(name: String = "Lesson") = Event(uid = name, calendar = store.calendars!!.first().id, name = name, start = start, end = start.plusHours(1))

    private fun ready() = assertTrue(run { store.ready() })

    @Test
    fun beginsWithOneCalendar() {
        ready()
        assertEquals(listOf("My calendar"), store.calendars!!.map { it.name })
        assertTrue(store.events.isEmpty())
    }

    @Test
    fun keepsEverything() {
        ready()
        val full = event().copy(
            place = "Here", note = "A\nB", repeat = Repeat.MONTH, until = LocalDate.of(2028, 1, 1), skipped = setOf(LocalDate.of(2027, 2, 4), LocalDate.of(2027, 3, 4)),
            reminder = Reminder.DAY, second = Reminder.HOUR, saved = 5,
        )
        val id = run { store.put(full) }
        assertEquals(full.copy(id = id), store.event(id))
        run { store.put(full.copy(id = id, name = "Other", skipped = emptySet())) }
        assertEquals(full.copy(id = id, name = "Other", skipped = emptySet()), store.events.single())
    }

    @Test
    fun keepsTheDaysOfTheWeek() {
        ready()
        val both = event().copy(repeat = Repeat.WEEK, every = 2, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        val id = run { store.put(both) }
        assertEquals(both.copy(id = id), store.event(id))
    }

    // The file of version 0.1.6: the events must still be there
    @Test
    fun readsTheOldDatabase() {
        val file = app.getDatabasePath("old.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE calendars (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, shown INTEGER NOT NULL)")
            db.execSQL(
                "CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE, " +
                    "calendar INTEGER NOT NULL REFERENCES calendars(id) ON DELETE CASCADE, name TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, " +
                    "start TEXT NOT NULL, finish TEXT NOT NULL, all_day INTEGER NOT NULL, repeat TEXT NOT NULL, until TEXT, reminder TEXT NOT NULL, saved INTEGER NOT NULL)",
            )
            db.execSQL("CREATE TABLE skipped (event INTEGER NOT NULL REFERENCES events(id) ON DELETE CASCADE, day TEXT NOT NULL, PRIMARY KEY (event, day)) WITHOUT ROWID")
            db.execSQL("INSERT INTO calendars VALUES (1, 'Mine', 5, 1)")
            db.execSQL("INSERT INTO events VALUES (7, 'u', 1, 'Lesson', 'Here', '', '2027-01-04T10:00', '2027-01-04T11:00', 0, 'WEEK', NULL, 'HOUR', 3)")
            db.execSQL("INSERT INTO skipped VALUES (7, '2027-01-11')")
            db.version = 1
        }
        val old = Store(app, "old.db")
        assertTrue(run { old.ready() })
        val lesson = Event(
            7, "u", 1, "Lesson", "Here", "", start, start.plusHours(1), repeat = Repeat.WEEK, skipped = setOf(LocalDate.of(2027, 1, 11)), reminder = Reminder.HOUR, saved = 3,
        )
        assertEquals(listOf(lesson), old.events)
        run { old.put(lesson.copy(every = 2)) }
        assertEquals(2, old.event(7)!!.every)
    }

    // The file of version 0.1.11, which had only one reminder
    @Test
    fun readsTheDatabaseWithOneReminder() {
        val file = app.getDatabasePath("second.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE calendars (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, shown INTEGER NOT NULL)")
            db.execSQL(
                "CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE, " +
                    "calendar INTEGER NOT NULL REFERENCES calendars(id) ON DELETE CASCADE, name TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, " +
                    "start TEXT NOT NULL, finish TEXT NOT NULL, all_day INTEGER NOT NULL, repeat TEXT NOT NULL, until TEXT, reminder TEXT NOT NULL, saved INTEGER NOT NULL, " +
                    "every INTEGER NOT NULL DEFAULT 1, weekdays TEXT NOT NULL DEFAULT '')",
            )
            db.execSQL("CREATE TABLE skipped (event INTEGER NOT NULL REFERENCES events(id) ON DELETE CASCADE, day TEXT NOT NULL, PRIMARY KEY (event, day)) WITHOUT ROWID")
            db.execSQL("INSERT INTO calendars VALUES (1, 'Mine', 5, 1)")
            db.execSQL("INSERT INTO events VALUES (7, 'u', 1, 'Lesson', 'Here', '', '2027-01-04T10:00', '2027-01-04T11:00', 0, 'WEEK', NULL, 'HOUR', 3, 2, '14')")
            db.version = 2
        }
        val old = Store(app, "second.db")
        assertTrue(run { old.ready() })
        val lesson = Event(
            7, "u", 1, "Lesson", "Here", "", start, start.plusHours(1), repeat = Repeat.WEEK, reminder = Reminder.HOUR, saved = 3,
            every = 2, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY),
        )
        assertEquals(listOf(lesson), old.events)
        run { old.put(lesson.copy(second = Reminder.DAY)) }
        assertEquals(listOf(Reminder.DAY, Reminder.HOUR), old.event(7)!!.reminders)
    }

    @Test
    fun usualReminders() {
        val settings = app.settings
        settings.reminder = Reminder.HOUR
        // Nothing was chosen for whole days yet
        assertEquals(Reminder.START, settings.usualReminder(true))
        settings.allDayReminder = Reminder.NEVER
        assertEquals(Reminder.HOUR to Reminder.NEVER, settings.usualReminder(false) to settings.usualReminder(true))
    }

    @Test
    fun deletedAndBack() {
        ready()
        val id = run { store.put(event()) }
        val before = store.event(id)!!
        run { store.delete(id) }
        val other = run { store.put(event("Other")) }
        assertNotEquals(id, other)
        run { store.put(before) }
        assertEquals(before, store.event(id))
    }

    @Test
    fun oneDay() {
        ready()
        val id = run { store.put(event().copy(repeat = Repeat.DAY, until = LocalDate.of(2027, 1, 5))) }
        run { store.split(store.event(id)!!, LocalDate.of(2027, 1, 4), event("Alone")) }
        assertEquals(setOf(LocalDate.of(2027, 1, 4)), store.event(id)!!.skipped)
        assertEquals(2, store.events.size)
        // Its last day
        run { store.skip(store.event(id)!!, LocalDate.of(2027, 1, 5)) }
        assertEquals(listOf("Alone"), store.events.map { it.name })
    }

    @Test
    fun calendars() {
        ready()
        val first = store.calendars!!.single()
        run { store.deleteCalendar(first.id) }
        assertEquals(1, store.calendars!!.size)
        val work = run { store.put(EventCalendar(0, "Work", 1)) }
        run { store.put(event().copy(calendar = work)) }
        run { store.put(EventCalendar(work, "Work", 1, isShown = false)) }
        assertEquals(1, store.events.size)
        assertTrue(store.shown.isEmpty())
        run { store.deleteCalendar(work) }
        assertTrue(store.events.isEmpty())
        // "Undo" of an event whose calendar is gone
        run { store.put(event().copy(calendar = work)) }
        assertEquals(first.id, store.events.single().calendar)
    }

    @Test
    fun addsFromFiles() {
        ready()
        run { store.put(event("known")) }
        val found = listOf(FromFile(event("known"), null, null), FromFile(event("a"), "WORK", 7), FromFile(event("b"), "Work", 8), FromFile(event("c"), null, null))
        assertEquals(3, run { store.add(found, 0) })
        assertEquals(listOf("My calendar", "WORK"), store.calendars!!.map { it.name })
        assertEquals(7, store.calendars!!.last().color)
        assertEquals(0, run { store.add(found, 0) })
        assertEquals(4, store.events.size)
    }

    // A newer backup, in which one day was changed by itself
    @Test
    fun changedDayIsNotThereTwice() {
        ready()
        val day = LocalDate.of(2027, 1, 5)
        val id = run { store.put(event("series").copy(repeat = Repeat.DAY)) }
        val before = store.event(id)!!
        run { store.split(before, day, event("Alone")) }
        val newer = store.events.map { FromFile(it, null, null) }
        assertEquals("series/20270105", store.events.last().uid)
        // As it was before
        run { store.delete(store.events.last().id) }
        run { store.put(before) }
        assertEquals(1, run { store.add(newer, 0) })
        assertEquals(setOf(day), store.event(id)!!.skipped)
        // The day came back, and is changed once more
        run { store.put(before) }
        run { store.split(before, day, event("Again")) }
        assertEquals(3, store.events.size)
    }

    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Test
    fun alarm() {
        ready()
        val soon = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusHours(3)
        val id = run { store.put(event().copy(start = soon, end = soon.plusHours(1), reminder = Reminder.HOUR)) }
        val at = soon.minusHours(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        waitFor("alarm") { alarms.size == 1 && alarms.single().triggerAtMs == at }
        // Android forgets it when the phone is turned off
        app.getSystemService(AlarmManager::class.java).cancel(alarms.single().operation!!)
        assertTrue(alarms.isEmpty())
        app.sendBroadcast(Intent(app, ReminderReceiver::class.java).setAction(Intent.ACTION_BOOT_COMPLETED))
        waitFor("alarm after a restart") { alarms.size == 1 }
        run { store.delete(id) }
        waitFor("no alarm") { alarms.isEmpty() }
    }

    @Test
    fun rings() {
        ready()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val id = run { store.put(event().copy(start = now.plusMinutes(5), end = now.plusHours(1), reminder = Reminder.TEN_MINUTES)) }
        // The check that began with "put" must be over
        run { app.reminders.check() }
        // The phone was off when it was due
        app.settings.remindedUntil = System.currentTimeMillis() - 20 * 60 * 1000
        run { app.reminders.check() }
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        assertEquals("Lesson", shown.getNotification("$id", 0).extras.getString("android.title"))
        app.reminders.hide(id)
        // Only once
        run { app.reminders.check() }
        assertNull(shown.getNotification("$id", 0))
    }

    // The button in the notification
    @Test
    fun ringsAgain() {
        ready()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val id = run { store.put(event().copy(start = now.plusMinutes(5), end = now.plusHours(1), reminder = Reminder.TEN_MINUTES)) }
        run { app.reminders.check() }
        app.settings.remindedUntil = System.currentTimeMillis() - 20 * 60 * 1000
        run { app.reminders.check() }
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        val button = shown.getNotification("$id", 0).actions.single()
        assertEquals("In 10 minutes", button.title)
        button.actionIntent.send()
        waitFor("put off") { laterOf(app.settings.later).size == 1 && alarms.isNotEmpty() }
        assertNull(shown.getNotification("$id", 0))
        val later = laterOf(app.settings.later).single()
        run { app.reminders.check() }
        assertEquals(listOf(later.at), alarms.map { it.triggerAtMs })
        assertNull(shown.getNotification("$id", 0))
        // Ten minutes are over
        app.settings.later = "$id ${later.day} ${System.currentTimeMillis() - 1}"
        run { app.reminders.check() }
        assertEquals("Lesson", shown.getNotification("$id", 0).extras.getString("android.title"))
        assertEquals("", app.settings.later)
        // Changed meanwhile
        run { app.reminders.remindAgain(id, later.day) }
        app.reminders.forget(id)
        assertEquals("", app.settings.later)
    }

    // Put off, and then the second reminder rings at almost the same time
    @Test
    fun ringsOnlyOnce() {
        ready()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val id = run { store.put(event().copy(start = now, end = now.plusHours(1), reminder = Reminder.TEN_MINUTES, second = Reminder.START)) }
        run { app.reminders.check() }
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
        app.settings.later = "$id ${now.toLocalDate()} ${System.currentTimeMillis() + 60_000}"
        // Nothing is due yet, so it waits
        run { app.reminders.check() }
        assertEquals(1, laterOf(app.settings.later).size)
        app.settings.remindedUntil = System.currentTimeMillis() - 5 * 60 * 1000
        run { app.reminders.check() }
        assertEquals("Lesson", shown.getNotification("$id", 0).extras.getString("android.title"))
        assertEquals("", app.settings.later)
        assertTrue(alarms.isEmpty())
    }

    // Somebody shares one day, and later all of them
    @Test
    fun oneDayAndThenAll() {
        ready()
        val day = LocalDate.of(2027, 1, 5)
        val all = event("series").copy(repeat = Repeat.DAY)
        run { store.add(listOf(FromFile(event().copy(uid = "series/20270105", start = day.atTime(10, 0), end = day.atTime(11, 0)), null, null)), 0) }
        run { store.add(listOf(FromFile(all, null, null)), 0) }
        assertEquals(setOf(day), store.events.single { it.uid == "series" }.skipped)
        assertEquals(2, store.events.size)
    }

    @Test
    fun fileAndBack() {
        ready()
        val work = run { store.put(EventCalendar(0, "Work", 0xFF123456.toInt())) }
        run { store.put(event("a").copy(calendar = work, repeat = Repeat.WEEK, reminder = Reminder.DAY)) }
        run { store.put(event("b")) }
        val before = store.events
        val uri = Uri.parse("content://files/calendar.ics")
        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(uri, out)
        app.files.save(uri)
        assertEquals("2 events backed up", news())

        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(out.toByteArray()) }
        app.files.look(uri)
        assertEquals("All events of this file are here already", news())

        // Everything is lost
        run { store.deleteCalendar(work) }
        run { store.delete(store.events.single().id) }
        app.files.look(uri)
        waitFor("question") { app.files.found != null }
        assertEquals(2, app.files.found!!.new.size)
        app.files.restore(app.files.found!!)
        assertEquals("2 events restored", news())
        assertEquals(before.map { it.copy(id = 0, calendar = 0, saved = 0) }, store.events.map { it.copy(id = 0, calendar = 0, saved = 0) })
        assertEquals(listOf("My calendar" to before[1].name, "Work" to before[0].name).toSet(), store.events.map { one -> store.calendars!!.first { it.id == one.calendar }.name to one.name }.toSet())
    }

    private fun news(): String {
        var text: String? = null
        waitFor("news") {
            text = app.files.news.tryReceive().getOrNull()
            text != null
        }
        return text!!
    }

    @Test
    fun neverOnline() {
        val wanted = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(wanted.none { "INTERNET" in it || "NETWORK" in it })
    }
}
