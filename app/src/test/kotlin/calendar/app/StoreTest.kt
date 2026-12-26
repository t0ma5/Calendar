package calendar.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.FromFile
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
            reminder = Reminder.HOUR, saved = 5,
        )
        val id = run { store.put(full) }
        assertEquals(full.copy(id = id), store.event(id))
        run { store.put(full.copy(id = id, name = "Other", skipped = emptySet())) }
        assertEquals(full.copy(id = id, name = "Other", skipped = emptySet()), store.events.single())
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
