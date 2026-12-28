package calendar.app

import calendar.app.data.Event
import calendar.app.data.Later
import calendar.app.data.LinkKind
import calendar.app.data.Occurrence
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import calendar.app.data.Stored
import calendar.app.data.canMoveAll
import calendar.app.data.changeAll
import calendar.app.data.daysOf
import calendar.app.data.dueRings
import calendar.app.data.excerpt
import calendar.app.data.given
import calendar.app.data.isDue
import calendar.app.data.laterOf
import calendar.app.data.links
import calendar.app.data.marks
import calendar.app.data.nextChange
import calendar.app.data.nextRing
import calendar.app.data.partsOf
import calendar.app.data.place
import calendar.app.data.placeLinks
import calendar.app.data.ring
import calendar.app.data.search
import calendar.app.data.suggestions
import calendar.app.data.textOf
import calendar.app.data.tooLate
import calendar.app.data.tooOld
import calendar.app.data.upcoming
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val Helsinki = ZoneId.of("Europe/Helsinki")

private fun day(text: String): LocalDate = LocalDate.parse(text)
private fun time(text: String): LocalDateTime = LocalDateTime.parse(text)
private fun millis(text: String) = time(text).atZone(Helsinki).toInstant().toEpochMilli()

private fun event(start: String, end: String = start, repeat: Repeat = Repeat.NEVER, allDay: Boolean = false, id: Long = 1) =
    Event(id, "uid $id", 1, "Event $id", start = time(start), end = time(end), repeat = repeat, allDay = allDay)

class EventsTest {
    private fun days(event: Event, from: String, count: Int) = event.occurrencesFrom(day(from)).take(count).map { it.day.toString() }.toList()

    @Test
    fun endOfTheMonth() {
        val event = event("2027-01-31T10:00", "2027-01-31T11:00", Repeat.MONTH)
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30"), days(event, "2027-01-01", 4))
        // Not counted from the short month
        assertEquals(listOf("2027-02-28", "2027-03-31"), days(event, "2027-02-28", 2))
        assertEquals(listOf("2027-03-31"), days(event, "2027-03-01", 1))
    }

    @Test
    fun leapDay() {
        val event = event("2024-02-29T00:00", repeat = Repeat.YEAR, allDay = true)
        assertEquals(listOf("2027-02-28", "2028-02-29"), days(event, "2026-12-27", 2))
    }

    @Test
    fun overNewYear() {
        val event = event("2026-12-31T20:00", "2027-01-01T02:00", Repeat.DAY)
        val days = daysOf(listOf(event), day("2026-12-30"), day("2027-01-02"))
        assertNull(days[day("2026-12-30")])
        assertEquals(1, days[day("2026-12-31")]!!.size)
        // The end of the first one and the start of the second one
        assertEquals(2, days[day("2027-01-01")]!!.size)
        // The one that began the day before is found, too
        assertEquals(2, daysOf(listOf(event), day("2027-03-05"), day("2027-03-05"))[day("2027-03-05")]!!.size)
    }

    @Test
    fun untilAndSkipped() {
        val event = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.WEEK).copy(until = day("2027-01-25"), skipped = setOf(day("2027-01-11")))
        assertEquals(listOf("2027-01-04", "2027-01-18", "2027-01-25"), days(event, "2020-01-01", 9))
        assertNull(event.occurrenceOn(day("2027-01-11")))
        assertEquals(day("2027-01-25"), event.nearest(day("2030-01-01"))!!.day)
        assertTrue(event.hasAny)
        assertFalse(event.copy(until = day("2027-01-05"), skipped = setOf(day("2027-01-04"))).hasAny)
    }

    // What ends at midnight is not on the next day
    @Test
    fun midnight() {
        val evening = Occurrence(event("2027-01-04T22:00", "2027-01-05T00:00"), time("2027-01-04T22:00"))
        assertEquals(day("2027-01-04"), evening.lastDay)
        val moment = Occurrence(event("2027-01-05T00:00"), time("2027-01-05T00:00"))
        assertEquals(day("2027-01-05"), moment.lastDay)
        val whole = event("2027-01-04T00:00", "2027-01-05T00:00", allDay = true)
        assertEquals(day("2027-01-05"), Occurrence(whole, whole.start).lastDay)
    }

    @Test
    fun allDayOnAndOff() {
        val evening = event("2027-01-04T23:00", "2027-01-05T00:00").withAllDay(true)
        assertEquals(time("2027-01-04T00:00") to time("2027-01-04T00:00"), evening.start to evening.end)
        val night = event("2027-01-04T23:00", "2027-01-05T01:00").withAllDay(true)
        assertEquals(time("2027-01-05T00:00"), night.end)
        // The end that is typed can be before the start
        assertEquals(time("2027-01-04T00:00"), event("2027-01-04T23:00", "2027-01-02T01:00").withAllDay(true).end)
        val back = evening.withAllDay(false)
        assertEquals(time("2027-01-04T09:00") to time("2027-01-04T10:00"), back.start to back.end)
    }

    @Test
    fun mustBeOverBeforeItComesAgain() {
        assertTrue(event("2027-01-04T10:00", "2027-01-05T10:00", Repeat.DAY).canRepeat)
        assertFalse(event("2027-01-04T10:00", "2027-01-05T10:01", Repeat.DAY).canRepeat)
        assertFalse(event("2027-01-04T00:00", "2027-01-05T00:00", Repeat.DAY, allDay = true).canRepeat)
        assertTrue(event("2027-01-04T00:00", "2027-01-10T00:00", Repeat.WEEK, allDay = true).canRepeat)
    }

    @Test
    fun changingAll() {
        val weekly = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.WEEK).copy(skipped = setOf(day("2027-01-11")))
        val shown = weekly.occurrenceOn(day("2027-01-18"))!!
        // From Monday 10:00 to Tuesday 12:00
        val now = changeAll(weekly, shown, weekly.copy(name = "New", start = time("2027-01-19T12:00"), end = time("2027-01-19T12:30"), skipped = emptySet()))
        assertEquals(time("2027-01-05T12:00"), now.start)
        assertEquals(time("2027-01-05T12:30"), now.end)
        assertEquals("New", now.name)
        assertEquals(setOf(day("2027-01-12")), now.skipped)
    }

    @Test
    fun changingOnlyTheNameMovesNothing() {
        val monthly = event("2027-01-31T10:00", "2027-01-31T11:00", Repeat.MONTH)
        val shown = monthly.occurrenceOn(day("2027-02-28"))!!
        val now = changeAll(monthly, shown, monthly.copy(name = "New", start = shown.start, end = shown.end))
        assertEquals(monthly.copy(name = "New"), now)
        // And to the 27th for all months
        val moved = changeAll(monthly, shown, monthly.copy(start = time("2027-02-27T10:00"), end = time("2027-02-27T11:00")))
        assertEquals(time("2027-01-27T10:00"), moved.start)
    }

    // Monthly on the 31st from another calendar, without the short months, is moved to the 15th
    @Test
    fun shortMonthsComeBack() {
        val all = event("2027-01-31T10:00", "2027-01-31T11:00", Repeat.MONTH).copy(until = day("2027-12-31"))
        val short = listOf("2027-02-28", "2027-04-30", "2027-06-30", "2027-09-30", "2027-11-30").map(::day).toSet()
        fun moved(event: Event): Event {
            val shown = event.occurrenceOn(day("2027-03-31"))!!
            return changeAll(event, shown, event.copy(start = time("2027-03-15T10:00"), end = time("2027-03-15T11:00")))
        }
        // May was deleted by hand
        assertEquals(setOf(day("2027-05-15")), moved(all.copy(skipped = short + day("2027-05-31"))).skipped)
        // Here only February was, by hand
        assertEquals(setOf(day("2027-02-15")), moved(all.copy(skipped = setOf(day("2027-02-28")))).skipped)
    }

    @Test
    fun reminders() {
        val lesson = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.WEEK).copy(reminder = Reminder.HOUR)
        val holiday = event("2027-01-06T00:00", allDay = true, id = 2).copy(reminder = Reminder.DAY)
        val both = listOf(lesson, holiday)
        assertEquals(millis("2027-01-04T09:00"), nextRing(both, millis("2027-01-01T00:00"), Helsinki)!!.at)
        // 9:00 on the day before
        assertEquals(millis("2027-01-05T09:00"), nextRing(both, millis("2027-01-04T09:00"), Helsinki)!!.at)
        assertEquals(millis("2027-01-11T09:00"), nextRing(both, millis("2027-01-05T09:00"), Helsinki)!!.at)
        assertNull(nextRing(listOf(holiday), millis("2027-01-05T09:00"), Helsinki))
    }

    @Test
    fun missedReminders() {
        val lesson = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.DAY).copy(reminder = Reminder.HOUR)
        fun due(last: String, now: String, event: Event = lesson) = dueRings(listOf(event), millis(last), millis(now), Helsinki).map { it.occurrence.day }
        assertEquals(listOf(day("2027-01-04")), due("2027-01-04T08:00", "2027-01-04T09:00"))
        // It rang already
        assertEquals(emptyList<LocalDate>(), due("2027-01-04T09:00", "2027-01-04T09:30"))
        // The phone was off for days: only the newest, and only if it isn't long over
        assertEquals(listOf(day("2027-01-08")), due("2027-01-04T08:00", "2027-01-08T10:30"))
        assertEquals(emptyList<LocalDate>(), due("2027-01-04T08:00", "2027-01-08T15:00"))
        // Typed at 9:30 for 10:00: nobody needs to be told at once
        assertEquals(emptyList<LocalDate>(), due("2027-01-04T08:00", "2027-01-04T09:31", lesson.copy(saved = millis("2027-01-04T09:30"))))
        // The clock was wrong when it was typed
        assertEquals(listOf(day("2027-01-04")), due("2027-01-04T08:00", "2027-01-04T09:00", lesson.copy(saved = millis("2030-01-01T00:00"))))
        // Without a length it is over at once, and still rings
        val moment = event("2027-01-04T10:00").copy(reminder = Reminder.START)
        assertEquals(listOf(day("2027-01-04")), due("2027-01-04T08:00", "2027-01-04T10:01", moment))
    }

    @Test
    fun twoReminders() {
        val lesson = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.WEEK).copy(reminder = Reminder.HOUR, second = Reminder.DAY)
        fun next(after: String) = nextRing(listOf(lesson), millis(after), Helsinki)!!.let { it.at to it.occurrence.day }
        assertEquals(millis("2027-01-10T10:00") to day("2027-01-11"), next("2027-01-04T09:00"))
        assertEquals(millis("2027-01-11T09:00") to day("2027-01-11"), next("2027-01-10T10:00"))
        fun due(last: String, now: String, event: Event = lesson) = dueRings(listOf(event), millis(last), millis(now), Helsinki).map { it.occurrence.day }
        // Both were missed: one notification
        assertEquals(listOf(day("2027-01-11")), due("2027-01-10T08:00", "2027-01-11T09:30"))
        // Each at its time
        assertEquals(listOf(day("2027-01-11")), due("2027-01-10T09:00", "2027-01-10T10:00"))
        assertEquals(emptyList<LocalDate>(), due("2027-01-10T10:00", "2027-01-11T08:59"))
        assertEquals(listOf(day("2027-01-11")), due("2027-01-10T10:00", "2027-01-11T09:00"))
        // Every day: what is on now is more important than tomorrow
        val daily = lesson.copy(repeat = Repeat.DAY)
        assertEquals(listOf(day("2027-01-08")), due("2027-01-08T08:00", "2027-01-08T10:30", daily))
        assertEquals(listOf(day("2027-01-09")), due("2027-01-08T08:00", "2027-01-08T11:30", daily))
    }

    @Test
    fun typedTooLate() {
        val soon = event("2027-01-04T10:00", "2027-01-04T11:00").copy(reminder = Reminder.HOUR, second = Reminder.TEN_MINUTES)
        assertEquals(emptyList<Reminder>(), tooLate(soon, time("2027-01-04T08:59")))
        assertEquals(listOf(Reminder.HOUR), tooLate(soon, time("2027-01-04T09:00")))
        assertEquals(listOf(Reminder.HOUR, Reminder.TEN_MINUTES), tooLate(soon, time("2027-01-04T09:55")))
        // Over itself: nobody expects anything
        assertEquals(emptyList<Reminder>(), tooLate(soon, time("2027-01-04T11:00")))
        assertEquals(listOf(Reminder.START), tooLate(event("2027-01-04T00:00", allDay = true).copy(reminder = Reminder.START), time("2027-01-04T12:00")))
    }

    @Test
    fun remindersAreTidy() {
        fun tidy(first: Reminder, second: Reminder, allDay: Boolean = false) =
            event("2027-01-04T00:00", allDay = allDay).copy(reminder = first, second = second).tidy().let { it.reminder to it.second }
        assertEquals(Reminder.DAY to Reminder.HOUR, tidy(Reminder.HOUR, Reminder.DAY))
        assertEquals(Reminder.HOUR to Reminder.NEVER, tidy(Reminder.HOUR, Reminder.HOUR))
        assertEquals(Reminder.HOUR to Reminder.NEVER, tidy(Reminder.NEVER, Reminder.HOUR))
        assertEquals(Reminder.NEVER to Reminder.NEVER, tidy(Reminder.NEVER, Reminder.NEVER))
        // For a whole day both are at 9:00
        assertEquals(Reminder.START to Reminder.NEVER, tidy(Reminder.HOUR, Reminder.TEN_MINUTES, allDay = true))
        assertEquals(Reminder.DAY to Reminder.START, tidy(Reminder.HOUR, Reminder.DAY, allDay = true))
    }

    @Test
    fun copies() {
        val lesson = weekly("2027-01-04", 2, MONDAY, THURSDAY).copy(note = "Book", reminder = Reminder.HOUR, skipped = setOf(day("2027-01-18")), until = day("2027-06-01"), saved = 5)
        val one = lesson.occurrenceOn(day("2027-01-21"))!!.alone()
        assertEquals(Event(calendar = lesson.calendar, name = lesson.name, note = "Book", start = time("2027-01-21T10:00"), end = one.end, reminder = Reminder.HOUR), one)
        assertEquals(day("2027-01-21"), one.end.toLocalDate())
    }

    private fun found(text: String) = links(text).map { it.kind to it.target }

    @Test
    fun webPages() {
        fun web(text: String) = found(text).also { all -> assertTrue(all.all { it.first == LinkKind.WEB }) }.map { it.second }
        assertEquals(listOf("https://meet.example.com/abc-def"), web("Join: https://meet.example.com/abc-def."))
        assertEquals(listOf("https://www.example.com"), web("(see www.example.com)"))
        assertEquals(listOf("https://zoom.example.us/j/123?pwd=a.b"), web("zoom.example.us/j/123?pwd=a.b, at ten"))
        assertEquals(listOf("https://example.com/a_(b)"), web("https://example.com/a_(b)"))
        assertEquals(listOf("http://Example.com/A"), web("<HTTP://Example.com/A>"))
        assertEquals(listOf("https://a.example/1", "https://b.example/2"), web("https://a.example/1\nhttps://b.example/2"))
        assertEquals(listOf("https://www.example.com/login?next=https://example.com/a"), web("www.example.com/login?next=https://example.com/a"))
        assertEquals(listOf("https://web.example.org/2020/http://example.com/"), web("web.example.org/2020/http://example.com/"))
        // Written without spaces
        assertEquals(listOf("https://zoom.example/j/1"), web("会議https://zoom.example/j/1。次"))
        for (none in listOf("Bring milk. And eggs", "and/or", "notes.txt", "https://", "www.", "javascript:alert(1)", "file:///data/a", "intent://a#Intent;end", "")) assertEquals(none, emptyList<String>(), web(none))
        val text = "At www.example.com!"
        assertEquals("www.example.com", links(text).single().range.let(text::substring))
    }

    @Test
    fun numbersAndMail() {
        assertEquals(listOf(LinkKind.PHONE to "+358401234567"), found("Call +358 40 123 4567."))
        assertEquals(listOf(LinkKind.PHONE to "+358401234567"), found("+358 (0)40 1234567"))
        assertEquals(listOf(LinkKind.PHONE to "0401234567"), found("040-1234567"))
        assertEquals(listOf(LinkKind.PHONE to "5551234567"), found("(555) 123-4567"))
        for (text in listOf("Tel:+358401234567", "tel. +358 40 123 4567", "Puh.+358401234567", "電話+358401234567")) assertEquals(text, listOf(LinkKind.PHONE to "+358401234567"), found(text))
        assertEquals(listOf(LinkKind.PHONE to "0612345678"), found("06 12 34 56 78"))
        assertEquals(listOf(LinkKind.PHONE to "08001234567"), found("0800-1234567"))
        assertEquals(listOf(LinkKind.MAIL to "ann.lee+x@mail.example.com"), found("Write to ann.lee+x@mail.example.com."))
        // Dates, times, sums and codes
        for (none in listOf("04-01-2027", "05-12-2026 10:00", "Flight 04/01/2027 9:30", "03-05 0900", "05/12 10-12", "04 01 2027", "10:00 - 11:00", "2027-01-04", "04.01.2027", "0900-1700", "0900 - 1700", "09:00 - 17:00", "1 000 000", "Room 0123", "12345678", "a@b")) assertEquals(none, emptyList<Any>(), found(none))
        // A number inside of an address
        assertEquals(listOf(LinkKind.WEB to "https://example.com/0401234567"), found("https://example.com/0401234567"))
    }

    @Test
    fun placesOnTheMap() {
        fun place(text: String) = placeLinks(text).map { it.kind to it.target }
        assertEquals(listOf(LinkKind.MAP to "Main street 1, Tampere"), place("Main street 1, Tampere"))
        assertEquals(listOf(LinkKind.WEB to "https://meet.example.com/a"), place("Online: https://meet.example.com/a"))
        assertTrue(place("").isEmpty())
    }

    // Nothing may hang on the longest note there can be
    @Test(timeout = 10_000)
    fun longNotes() {
        for (part in listOf("a", "a.", "0", "0 ", "www.", "a@", "(", "https://a", "https://a) ", "-", "a.b/", "www.a.co/" + ")".repeat(1990) + " ", "www.a.co/" + "(".repeat(990) + "]".repeat(990) + " ")) links(part.repeat(100_000 / part.length))
    }

    // On 28 March 2027 the hour from 3:00 to 4:00 doesn't exist in Finland
    @Test
    fun clocksChange() {
        val event = event("2027-03-27T03:30", "2027-03-27T04:30", Repeat.DAY).copy(reminder = Reminder.START)
        assertEquals(millis("2027-03-28T04:30"), nextRing(listOf(event), millis("2027-03-27T12:00"), Helsinki)!!.at)
        assertEquals(millis("2027-03-29T03:30"), nextRing(listOf(event), millis("2027-03-28T12:00"), Helsinki)!!.at)
        assertEquals(time("2027-03-29T03:30"), event.occurrenceOn(day("2027-03-29"))!!.start)
    }

    @Test
    fun besideEachOther() {
        val list = listOf(
            event("2027-01-04T10:00", "2027-01-04T12:00", id = 1),
            event("2027-01-04T11:00", "2027-01-04T13:00", id = 2),
            event("2027-01-04T12:00", "2027-01-04T14:00", id = 3),
            event("2027-01-04T15:00", "2027-01-04T15:00", id = 4),
            event("2027-01-03T23:00", "2027-01-04T01:00", id = 5),
            event("2027-01-04T00:00", allDay = true, id = 6),
        )
        val placed = place(daysOf(list, day("2027-01-04"), day("2027-01-04")).getValue(day("2027-01-04")), day("2027-01-04")).associateBy { it.one.event.id }
        assertEquals(listOf(0, 1, 0), listOf(1L, 2L, 3L).map { placed.getValue(it).column })
        assertEquals(listOf(2, 2, 2, 1), listOf(1L, 2L, 3L, 4L).map { placed.getValue(it).columns })
        // Long enough to be pressed
        assertEquals(15 * 60 + 30, placed.getValue(4).to)
        assertEquals(0 to 60, placed.getValue(5).let { it.from to it.to })
        assertNull(placed[6])
    }

    @Test
    fun searching() {
        val today = day("2027-01-10")
        val list = listOf(
            event("2027-01-01T10:00", id = 1).copy(name = "Dentist", place = "Tampere"),
            event("2027-02-01T10:00", id = 2).copy(name = "Dentist again"),
            event("2020-05-05T10:00", id = 3, repeat = Repeat.YEAR).copy(name = "Birthday", note = "Call the DENTIST"),
        )
        assertEquals(listOf(2L, 3L, 1L), search(list, "dent", today).map { it.event.id })
        assertEquals(day("2027-05-05"), search(list, "birth", today).single().day)
        assertEquals(listOf(1L), search(list, " tamp  DENT ", today).map { it.event.id })
        assertTrue(search(list, "  ", today).isEmpty())
    }

    @Test
    fun suggesting() {
        val list = listOf(
            event("2027-01-01T10:00", id = 1).copy(name = "Dentist", place = "Tampere"),
            event("2027-02-01T10:00", id = 2).copy(name = "dentist ", place = "Turku"),
            event("2027-03-01T10:00", id = 3).copy(name = "Call the dentist"),
            event("2027-03-01T10:00", id = 4).copy(name = "Student"),
            event("2027-03-01T10:00", id = 5).copy(name = "", note = "Dentist"),
        )
        fun found(typed: String) = suggestions(list, typed).map { it.id }
        // The newest of a name, and names that begin so first
        assertEquals(listOf(2L, 3L), found("Den"))
        assertEquals(listOf(3L), found(" the d "))
        assertEquals(emptyList<Long>(), found("entist"))
        assertEquals(listOf(4L), found("STUDENT"))
        // One letter says too little
        assertEquals(emptyList<Long>(), found(" d "))
        // Found in the middle of a word first, then at the start of one
        assertEquals(listOf(9L), suggestions(listOf(event("2027-01-01T10:00", id = 9).copy(name = "Student dentist")), "dent").map { it.id })
    }

    @Test
    fun usingANameAgain() {
        val before = event("2027-01-01T10:00", id = 1).copy(name = "Dentist ", place = "Tampere", calendar = 2, note = "Card", reminder = Reminder.DAY)
        val new = event("2027-05-01T12:00").copy(name = "den", calendar = 1)
        assertEquals(new.copy(name = "Dentist", place = "Tampere", calendar = 2), new.named(before, isPlaceTyped = false, isCalendarChosen = false))
        // What was typed or chosen stays
        assertEquals(new.copy(name = "Dentist", place = "Turku"), new.copy(place = "Turku").named(before, isPlaceTyped = true, isCalendarChosen = true))
    }

    @Test
    fun halfAnHour() {
        val lesson = event("2027-01-04T10:00", "2027-01-04T11:00").copy(reminder = Reminder.HALF_HOUR)
        assertEquals(listOf(Reminder.HALF_HOUR), tooLate(lesson, time("2027-01-04T09:31")))
        assertTrue(tooLate(lesson, time("2027-01-04T09:29")).isEmpty())
        assertEquals(Reminder.START, Reminder.HALF_HOUR.fitting(allDay = true))
        assertEquals(listOf(Reminder.NEVER, Reminder.START, Reminder.DAY), Reminder.choices(allDay = true))
    }

    // 4 January 2027 is a Monday
    private fun weekly(start: String, every: Int, vararg days: DayOfWeek) =
        event("${start}T10:00", "${start}T11:00", Repeat.WEEK).copy(every = every, weekdays = days.toSet()).tidy()

    @Test
    fun severalDaysOfTheWeek() {
        val both = weekly("2027-01-07", 1, MONDAY, THURSDAY)
        assertEquals(listOf("2027-01-07", "2027-01-11", "2027-01-14", "2027-01-18"), days(both, "2027-01-01", 4))
        assertEquals(listOf("2027-03-04", "2027-03-08"), days(both, "2027-03-02", 2))
        val second = weekly("2027-01-07", 2, MONDAY, THURSDAY)
        // The Monday before the first Thursday is not one of them
        assertEquals(listOf("2027-01-07", "2027-01-18", "2027-01-21", "2027-02-01"), days(second, "2026-01-01", 4))
        assertEquals(listOf("2027-02-01"), days(second, "2027-01-22", 1))
        assertEquals(listOf("2027-01-04", "2027-01-18", "2027-02-01"), days(weekly("2027-01-04", 2), "2027-01-01", 3))
        // Every day that is asked for one by one gives the same as all at once
        for (event in listOf(both, second, weekly("2027-01-10", 3, SUNDAY, MONDAY, FRIDAY))) {
            val all = event.occurrencesFrom(day("2027-01-01")).takeWhile { it.day <= day("2027-06-30") }.map { it.day }.toSet()
            var at = day("2026-12-01")
            while (at <= day("2027-06-30")) {
                assertEquals("$at", at in all, event.occurrenceOn(at) != null)
                assertEquals("$at", at in all, event.numberOf(at) != null)
                at = at.plusDays(1)
            }
        }
        assertEquals(day("2027-01-21"), second.copy(until = day("2027-01-31")).nearest(day("2028-01-01"))!!.day)
    }

    @Test
    fun daysAreTidy() {
        // One day needs no list, and only weeks have one
        assertEquals(emptySet<DayOfWeek>(), weekly("2027-01-04", 1, MONDAY).weekdays)
        assertEquals(setOf(MONDAY, FRIDAY), weekly("2027-01-04", 1, FRIDAY).weekdays)
        val daily = weekly("2027-01-04", 2, FRIDAY).copy(repeat = Repeat.DAY).tidy()
        assertEquals(1 to emptySet<DayOfWeek>(), daily.every to daily.weekdays)
        // From Monday to Thursday it is long enough, from Thursday to Friday not
        val long = event("2027-01-04T10:00", "2027-01-06T10:00", Repeat.WEEK)
        assertTrue(long.copy(weekdays = setOf(MONDAY, THURSDAY)).canRepeat)
        assertFalse(long.copy(weekdays = setOf(MONDAY, THURSDAY, FRIDAY)).canRepeat)
    }

    @Test
    fun choosingDays() {
        val new = weekly("2027-01-07", 1).copy(id = 0)
        // Not back in time for a new one, in the same week for one that is there
        assertEquals(day("2027-01-11"), new.onDays(setOf(MONDAY)).start.toLocalDate())
        assertEquals(day("2027-01-04"), new.copy(id = 1).onDays(setOf(MONDAY)).start.toLocalDate())
        assertEquals(setOf(MONDAY, THURSDAY), new.onDays(setOf(MONDAY, THURSDAY)).weekdays)
        assertEquals(new, new.onDays(emptySet()))
        // Turned off and on again
        val opened = day("2027-01-07")
        assertEquals(new.start, new.onDays(setOf(MONDAY), opened).onDays(setOf(MONDAY, THURSDAY), opened).start)
        val both = weekly("2027-01-04", 1, MONDAY, THURSDAY)
        assertEquals(setOf(TUESDAY, THURSDAY), both.startingAt(time("2027-01-05T10:00")).weekdays)
        assertEquals(both.weekdays, both.startingAt(time("2027-01-07T10:00")).weekdays)
    }

    @Test
    fun changingAllDaysOfTheWeek() {
        val both = weekly("2027-01-04", 1, MONDAY, THURSDAY).copy(skipped = setOf(day("2027-01-07"), day("2027-01-11")))
        fun change(shown: String, edited: (Event) -> Event): Event {
            val one = both.occurrenceOn(day(shown))!!
            val new = changeAll(both, one, edited(both.copy(start = one.start, end = one.end)))
            // The day that was edited is always one of the new ones
            assertTrue(new.occurrenceOn(edited(both.copy(start = one.start, end = one.end)).start.toLocalDate()) != null)
            return new
        }
        assertEquals(both.copy(name = "New"), change("2027-01-21") { it.copy(name = "New") })
        // Thursday to Friday: the Mondays stay
        val friday = change("2027-01-21") { it.startingAt(time("2027-01-22T10:00")) }
        assertEquals(listOf("2027-01-04", "2027-01-15", "2027-01-18"), days(friday, "2027-01-01", 3))
        assertEquals(setOf(day("2027-01-08"), day("2027-01-11")), friday.skipped)
        // Without the Mondays
        val thursdays = change("2027-01-18") { it.onDays(setOf(THURSDAY)) }
        assertEquals(listOf("2027-01-14", "2027-01-21"), days(thursdays, "2027-01-01", 2))
        assertEquals(setOf(day("2027-01-07")), thursdays.skipped)
        // And without the Thursdays, from a Thursday
        assertEquals(day("2027-01-04"), change("2027-01-14") { it.onDays(setOf(MONDAY)) }.start.toLocalDate())
        // Every two weeks, seen on one of the weeks that would be left out
        val second = change("2027-01-14") { it.copy(every = 2) }
        assertEquals(listOf("2027-01-14", "2027-01-25"), days(second, "2027-01-01", 2))
        // A week later
        assertEquals(day("2027-01-11"), change("2027-01-21") { it.startingAt(time("2027-01-28T10:00")) }.start.toLocalDate())
    }

    @Test
    fun othersCantMoveAlong() {
        val second = weekly("2027-01-04", 2, MONDAY, THURSDAY)
        fun can(event: Event, shown: String, to: String) = canMoveAll(event, day(shown), event.copy(start = time("${shown}T10:00")).startingAt(time("${to}T10:00")))
        // Another day of the same week, and all of them two weeks or one week later
        assertTrue(can(second, "2027-01-18", "2027-01-19"))
        assertTrue(can(second, "2027-01-18", "2027-02-01"))
        assertTrue(can(second, "2027-01-18", "2027-01-25"))
        assertTrue(can(second, "2027-01-18", "2027-01-18"))
        // The Sunday before is in a week that is left out, and so is the Tuesday after
        assertFalse(can(second, "2027-01-18", "2027-01-17"))
        assertFalse(can(second, "2027-01-18", "2027-01-26"))
        assertFalse(can(weekly("2027-01-07", 2, THURSDAY, SUNDAY), "2027-01-10", "2027-01-11"))
        // It is on Mondays already
        val both = weekly("2027-01-04", 1, MONDAY, THURSDAY)
        assertFalse(can(both, "2027-01-21", "2027-01-25"))
        assertTrue(can(both, "2027-01-21", "2027-01-17"))
        // With only one day all can always move
        assertTrue(can(weekly("2027-01-04", 2), "2027-01-18", "2027-01-17"))
    }

    // It is as it was on the day that was edited, not on the day it began long ago
    @Test
    fun repeatingInAnotherWay() {
        val daily = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.DAY)
        fun change(shown: String, repeat: Repeat): Event {
            val one = daily.occurrenceOn(day(shown))!!
            return changeAll(daily, one, daily.copy(start = one.start, end = one.end, repeat = repeat))
        }
        assertEquals(day("2027-01-06"), change("2027-01-13", Repeat.WEEK).start.toLocalDate())
        assertEquals(day("2027-01-13"), change("2027-02-13", Repeat.MONTH).start.toLocalDate())
        assertEquals(day("2027-01-31"), change("2027-03-31", Repeat.MONTH).start.toLocalDate())
        assertEquals(day("2027-02-03"), change("2028-02-03", Repeat.YEAR).start.toLocalDate())
        assertEquals(day("2028-02-29"), change("2028-02-29", Repeat.YEAR).start.toLocalDate())
    }

    @Test
    fun againInTenMinutes() {
        val lesson = event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.DAY)
        val later = Later(1, day("2027-01-05"), millis("2027-01-05T09:10"))
        assertEquals(listOf(later, later.copy(event = 2)), laterOf(textOf(listOf(later, later.copy(event = 2)))))
        assertTrue(laterOf("").isEmpty())
        assertTrue(laterOf("nonsense;1 2 3").isEmpty())
        assertFalse(later.isDue(millis("2027-01-05T09:00")))
        assertTrue(later.isDue(millis("2027-01-05T09:10")))
        // The clock was set back by a day
        assertTrue(later.isDue(millis("2027-01-04T09:00")))
        assertEquals(day("2027-01-05"), later.ring(listOf(lesson), millis("2027-01-05T09:10"), Helsinki)!!.day)
        assertNull(later.ring(listOf(lesson.copy(skipped = setOf(day("2027-01-05")))), millis("2027-01-05T09:10"), Helsinki))
        assertNull(later.ring(emptyList(), millis("2027-01-05T09:10"), Helsinki))
        // The phone was off until the evening
        assertNull(later.ring(listOf(lesson), millis("2027-01-05T20:00"), Helsinki))
    }

    @Test
    fun whatComesNext() {
        val list = listOf(
            event("2027-01-04T10:00", "2027-01-04T11:00", Repeat.DAY, id = 1),
            event("2027-01-04T09:00", "2027-01-04T09:30", id = 2),
            event("2027-01-03T00:00", "2027-01-05T00:00", allDay = true, id = 3),
            event("2027-01-05T08:00", "2027-01-05T09:00", id = 4),
            event("2026-01-05T08:00", "2026-01-05T09:00", id = 5),
        )
        val now = time("2027-01-04T09:30")
        val next = upcoming(list, now, 4)
        assertEquals(listOf(3L to "2027-01-03", 1L to "2027-01-04", 4L to "2027-01-05", 1L to "2027-01-05"), next.map { it.event.id to it.day.toString() })
        assertEquals(time("2027-01-04T11:00"), nextChange(next, now))
        assertEquals(time("2027-01-05T00:00"), nextChange(next, time("2027-01-04T12:00")))
        assertEquals(time("2027-01-05T00:00"), nextChange(emptyList(), now))
    }

    // "Add to calendar" in another app
    @Test
    fun fromAnotherApp() {
        val now = time("2027-01-04T09:30")
        fun take(begin: Long?, end: Long? = null, allDay: Boolean = false, rule: String = "") = given(" Concert\nof the year ", "", "", begin, end, allDay, rule, now, Helsinki)
        val concert = take(millis("2027-02-01T19:00"), millis("2027-02-01T21:30")).event
        assertEquals("Concert of the year", concert.name)
        assertEquals(time("2027-02-01T19:00") to time("2027-02-01T21:30"), concert.start to concert.end)
        // Nothing said, or nonsense
        assertEquals(time("2027-01-04T10:00") to time("2027-01-04T11:00"), take(null).event.let { it.start to it.end })
        assertEquals(time("2027-01-04T10:00"), take(Long.MAX_VALUE, Long.MIN_VALUE + 1).event.start)
        assertEquals(time("2027-02-01T20:00"), take(millis("2027-02-01T19:00"), millis("2027-02-01T18:00")).event.end)
        // Whole days, as midnight in UTC or on this phone. The end is the first moment after them.
        val utc = { text: String -> time(text).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
        assertEquals(time("2027-02-01T00:00") to time("2027-02-02T00:00"), take(utc("2027-02-01T00:00"), utc("2027-02-03T00:00"), true).event.let { it.start to it.end })
        assertEquals(time("2027-02-01T00:00") to time("2027-02-01T00:00"), take(millis("2027-02-01T00:00"), millis("2027-02-02T00:00"), true).event.let { it.start to it.end })
        val monday = millis("2027-02-01T19:00")
        val weekly = take(monday, rule = "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH")
        assertEquals(Triple(Repeat.WEEK, 2, setOf(MONDAY, THURSDAY)), Triple(weekly.event.repeat, weekly.event.every, weekly.event.weekdays))
        assertFalse(weekly.isOnce)
        val unknown = take(monday, rule = "FREQ=MONTHLY;BYDAY=1MO")
        assertTrue(unknown.isOnce)
        assertEquals(Repeat.NEVER, unknown.event.repeat)
        assertTrue(take(monday, rule = "FREQ=DAILY;COUNT=many").isOnce)
    }

    @Test
    fun foundWords() {
        assertEquals(listOf(0..3, 8..11), marks("Dentist dentist", partsOf("DENT")))
        assertEquals(listOf(0..4), marks("Dentist", partsOf("dent enti")))
        assertTrue(marks("Dentist", partsOf("gym")).isEmpty())
        assertTrue(marks("Dentist", partsOf(" ")).isEmpty())
    }

    @Test
    fun piecesOfNotes() {
        val event = event("2027-01-01T10:00").copy(name = "Dentist", place = "Tampere", note = "Bring the card\nand the old pictures of the teeth")
        // The name or the place shows it already
        assertNull(excerpt(event, partsOf("dent tamp")))
        assertEquals("Bring the card and the old pictures of the teeth", excerpt(event, partsOf("dent card")))
        assertEquals("…pictures of the teeth", excerpt(event, partsOf("TEETH")))
        assertEquals("…teeth", excerpt(event.copy(note = "x".repeat(40) + "teeth"), partsOf("teeth")))
    }

    @Test
    fun oldBackups() {
        val files = (10..22).map { Stored("calendar-backup-2027-01-$it-120000.ics", "$it") } + Stored("holiday.ics", "x")
        assertEquals(listOf("12", "11", "10"), tooOld(files, files[12]).map { it.id })
        // The clock is wrong: the new one has the oldest name
        assertEquals(listOf("12", "11"), tooOld(files, files[0]).map { it.id })
    }
}
