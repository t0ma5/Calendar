package calendar.app

import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.IcsFile
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import calendar.app.data.fileName
import calendar.app.data.readIcs
import calendar.app.data.shared
import calendar.app.data.writeIcs
import java.io.IOException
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IcsTest {
    private val here = ZoneId.of("Europe/Helsinki")
    private val work = EventCalendar(1, "Work, and \"more\"; \\ too", 0xFFC85A54.toInt())

    private fun write(vararg events: Event) = StringBuilder().also { writeIcs(it, events.toList(), listOf(work)) }.toString()
    private fun read(text: String): IcsFile = readIcs(text.lineSequence(), here)

    // One event with these lines in it
    private fun one(vararg lines: String) = read((listOf("BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:1", "SUMMARY:Test") + lines + listOf("END:VEVENT", "END:VCALENDAR")).joinToString("\r\n"))
    private fun time(text: String): LocalDateTime = LocalDateTime.parse(text)
    private fun day(text: String): LocalDate = LocalDate.parse(text)

    @Test
    fun everythingComesBack() {
        val base = Event(uid = "a", calendar = 1, name = "Lunch, with Å; \\n is no line", start = time("2027-01-31T14:00"), end = time("2027-01-31T15:30"), saved = 0)
        val events = arrayOf(
            base.copy(place = "Café 🍰 ".repeat(30).trim(), note = "One\nTwo; three, four\n\n" + "ä".repeat(200)),
            base.copy(uid = "b", repeat = Repeat.MONTH, until = day("2027-12-31"), skipped = setOf(day("2027-02-28"), day("2027-04-30")), reminder = Reminder.TEN_MINUTES),
            base.copy(uid = "c", repeat = Repeat.DAY, reminder = Reminder.START),
            base.copy(uid = "d", repeat = Repeat.WEEK, reminder = Reminder.HOUR, until = day("2027-02-14")),
            base.copy(uid = "e", start = time("2028-02-29T00:00"), end = time("2028-03-01T00:00"), allDay = true, repeat = Repeat.YEAR, reminder = Reminder.DAY, skipped = setOf(day("2029-02-28"))),
            base.copy(uid = "f", start = time("2027-01-31T00:00"), end = time("2027-01-31T00:00"), allDay = true, reminder = Reminder.START, until = null),
            base.copy(uid = "g", start = time("2027-01-31T23:59"), end = time("2027-01-31T23:59"), reminder = Reminder.DAY, name = ""),
            base.copy(uid = "m", reminder = Reminder.HALF_HOUR),
            base.copy(uid = "k", reminder = Reminder.DAY, second = Reminder.TEN_MINUTES),
            base.copy(uid = "l", start = time("2027-01-31T00:00"), end = time("2027-01-31T00:00"), allDay = true, reminder = Reminder.DAY, second = Reminder.START),
            // The start is a Sunday
            base.copy(uid = "h", repeat = Repeat.WEEK, every = 2),
            base.copy(uid = "i", repeat = Repeat.WEEK, every = 3, weekdays = setOf(SUNDAY, MONDAY, THURSDAY), skipped = setOf(day("2027-02-15"))),
            base.copy(uid = "j", repeat = Repeat.WEEK, weekdays = setOf(SUNDAY, FRIDAY), until = day("2027-05-01")),
        )
        val text = write(*events)
        assertTrue(text.split("\r\n").all { it.toByteArray().size <= 75 })
        val file = read(text)
        assertEquals(events.toList().map { it.copy(calendar = 0) }, file.events.map { it.event })
        assertEquals(listOf(0, 0, 0, 0), listOf(file.once, file.reminders, file.broken, file.others))
        assertTrue(file.events.all { it.calendar == work.name && it.color == work.color })
    }

    // The backup sees by the file whether something changed
    @Test
    fun sameEventsSameFile() {
        val event = Event(uid = "a", calendar = 1, name = "A", start = time("2027-01-31T14:00"), end = time("2027-01-31T15:30"), skipped = setOf(day("2027-02-28"), day("2027-03-31")), repeat = Repeat.MONTH)
        assertEquals(write(event), write(event.copy(skipped = setOf(day("2027-03-31"), day("2027-02-28")))))
    }

    @Test
    fun timeZones() {
        val start = { line: String -> one(line).events.single().event.start }
        assertEquals(time("2027-01-04T14:00"), start("DTSTART:20270104T140000"))
        assertEquals(time("2027-01-04T16:00"), start("DTSTART:20270104T140000Z"))
        assertEquals(time("2027-01-04T21:00"), start("DTSTART;TZID=America/New_York:20270104T140000"))
        assertEquals(time("2027-01-04T21:00"), start("DTSTART;TZID=\"/mozilla.org/20050126_1/America/New_York\":20270104T140000"))
        // Nobody knows it: as it is written
        assertEquals(time("2027-01-04T14:00"), start("DTSTART;TZID=My zone:20270104T140000"))
    }

    @Test
    fun ends() {
        val end = { lines: Array<String> -> one(*lines).events.single().event.end }
        assertEquals(time("2027-01-04T15:30"), end(arrayOf("DTSTART:20270104T140000", "DURATION:PT1H30M")))
        assertEquals(time("2027-01-04T14:00"), end(arrayOf("DTSTART:20270104T140000")))
        assertEquals(time("2027-01-05T00:00"), end(arrayOf("DTSTART;VALUE=DATE:20270104", "DTEND;VALUE=DATE:20270106")))
        assertEquals(time("2027-01-05T00:00"), end(arrayOf("DTSTART;VALUE=DATE:20270104", "DURATION:P2D")))
        assertEquals(time("2027-01-04T00:00"), end(arrayOf("DTSTART;VALUE=DATE:20270104", "DTEND;VALUE=DATE:20270104")))
        // Before the start
        assertEquals(time("2027-01-04T14:00"), end(arrayOf("DTSTART:20270104T140000", "DTEND:20270104T130000")))
    }

    // 4 January 2027 is a Monday
    @Test
    fun repeats() {
        fun repeat(rule: String, start: String = "DTSTART:20270104T140000", vararg more: String): Pair<Repeat, LocalDate?> {
            val file = one(start, "RRULE:$rule", *more)
            val event = file.events.single().event
            assertEquals(if (event.repeat == Repeat.NEVER) 1 else 0, file.once)
            return event.repeat to event.until
        }
        assertEquals(Repeat.WEEK to null, repeat("FREQ=WEEKLY;BYDAY=MO;WKST=SU;INTERVAL=1"))
        assertEquals(Repeat.DAY to day("2027-01-06"), repeat("FREQ=DAILY;COUNT=3"))
        assertEquals(Repeat.DAY to day("2027-01-08"), repeat("FREQ=DAILY;UNTIL=20270108"))
        // 14:00 on the 8th is after the end
        assertEquals(Repeat.DAY to day("2027-01-07"), repeat("FREQ=DAILY;UNTIL=20270108T100000Z"))
        assertEquals(Repeat.DAY to day("2027-01-08"), repeat("FREQ=DAILY;UNTIL=20270108T120000Z"))
        assertEquals(Repeat.MONTH to null, repeat("FREQ=MONTHLY;BYMONTHDAY=4"))
        assertEquals(Repeat.MONTH to null, repeat("FREQ=MONTHLY;BYMONTHDAY=-1", "DTSTART:20270131T140000"))
        assertEquals(Repeat.YEAR to null, repeat("FREQ=YEARLY;BYMONTH=1;BYMONTHDAY=4"))
        // Fossify writes the time in UTC: that is Sunday, on the phone it is Monday
        assertEquals(Repeat.WEEK to null, repeat("FREQ=WEEKLY;BYDAY=MO", "DTSTART:20270103T230000Z"))
        for (unknown in listOf(
            "FREQ=WEEKLY;INTERVAL=0", "FREQ=WEEKLY;INTERVAL=100", "FREQ=DAILY;INTERVAL=2", "FREQ=MONTHLY;INTERVAL=2", "FREQ=WEEKLY;BYDAY=TU", "FREQ=WEEKLY;BYDAY=TU,TH", "FREQ=WEEKLY;BYDAY=MO,XX", "FREQ=MONTHLY;BYDAY=1MO", "FREQ=MONTHLY;BYMONTHDAY=-1",
            "FREQ=DAILY;BYDAY=TU", "FREQ=YEARLY;BYMONTH=2", "FREQ=HOURLY", "FREQ=DAILY;BYHOUR=9", "nonsense",
        )) assertEquals(unknown, Repeat.NEVER to null, repeat(unknown))
        // It is longer than a day
        assertEquals(Repeat.NEVER to null, repeat("FREQ=DAILY", "DTSTART:20270104T140000", "DTEND:20270106T140000"))
    }

    @Test
    fun severalDaysOfTheWeek() {
        fun repeat(rule: String, start: String = "DTSTART:20270104T140000", vararg more: String): Triple<Int, Set<DayOfWeek>, LocalDate?>? {
            val event = one(start, "RRULE:$rule", *more).events.single().event
            return if (event.repeat == Repeat.WEEK) Triple(event.every, event.weekdays, event.until) else null
        }
        val both = setOf(MONDAY, THURSDAY)
        assertEquals(Triple(1, both, null), repeat("FREQ=WEEKLY;BYDAY=MO,TH"))
        assertEquals(Triple(2, emptySet<DayOfWeek>(), null), repeat("FREQ=WEEKLY;INTERVAL=2;WKST=SU"))
        // 4, 7, 18 and 21 January
        assertEquals(Triple(2, both, day("2027-01-21")), repeat("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;WKST=SU;COUNT=4"))
        assertEquals(Triple(1, setOf(MONDAY, FRIDAY), null), repeat("FREQ=DAILY;BYDAY=MO,FR"))
        // Which Sunday belongs to this Monday? Only without left out weeks it is the same.
        assertEquals(null, repeat("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU;WKST=SU"))
        assertEquals(Triple(1, setOf(MONDAY, SUNDAY), null), repeat("FREQ=WEEKLY;BYDAY=MO,SU;WKST=SU"))
        assertEquals(Triple(2, setOf(MONDAY, SUNDAY), null), repeat("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU"))
        // Monday evening in New York is Tuesday here
        assertEquals(Triple(1, setOf(TUESDAY, FRIDAY), null), repeat("FREQ=WEEKLY;BYDAY=MO,TH", "DTSTART;TZID=America/New_York:20270104T200000"))
        // Fossify: the time in UTC is on Sunday, the days are those of the phone
        assertEquals(Triple(1, setOf(MONDAY, SUNDAY), null), repeat("FREQ=WEEKLY;BYDAY=SU,MO", "DTSTART:20270103T230000Z", "X-FOSSIFY-CATEGORY-COLOR:-1"))
        assertEquals(Triple(2, setOf(MONDAY, DayOfWeek.WEDNESDAY), null), repeat("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE", "DTSTART:20270103T230000Z", "X-FOSSIFY-CATEGORY-COLOR:-1"))
        // From Thursday on it would still go on when the next one begins
        assertEquals(null, repeat("FREQ=WEEKLY;BYDAY=MO,TH,FR", "DTSTART:20270104T140000", "DTEND:20270106T140000"))
    }

    @Test
    fun reminders() {
        fun reminder(vararg triggers: String, start: String = "DTSTART:20270104T140000"): Pair<Reminder, Int> {
            val file = one(start, "DURATION:${if (start.contains("DATE")) "P1D" else "PT1H"}", *triggers.flatMap { listOf("BEGIN:VALARM", it, "END:VALARM") }.toTypedArray())
            return file.events.single().event.reminder to file.reminders
        }
        assertEquals(Reminder.TEN_MINUTES to 0, reminder("TRIGGER:-PT10M"))
        assertEquals(Reminder.DAY to 0, reminder("TRIGGER;RELATED=START:-P1D"))
        assertEquals(Reminder.HOUR to 0, reminder("TRIGGER;RELATED=END:-PT2H"))
        assertEquals(Reminder.HOUR to 0, reminder("TRIGGER;VALUE=DATE-TIME:20270104T110000Z"))
        assertEquals(Reminder.TEN_MINUTES to 1, reminder("TRIGGER:-PT15M"))
        assertEquals(Reminder.HALF_HOUR to 0, reminder("TRIGGER:-PT30M"))
        assertEquals(Reminder.HALF_HOUR to 1, reminder("TRIGGER:-PT25M"))
        // Between two of them the earlier one
        assertEquals(Reminder.HOUR to 1, reminder("TRIGGER:-PT45M"))
        assertEquals(Reminder.HALF_HOUR to 1, reminder("TRIGGER:-PT20M"))
        assertEquals(Reminder.DAY to 1, reminder("TRIGGER:-P1W"))
        assertEquals(Reminder.HOUR to 0, reminder("TRIGGER:-PT10M", "TRIGGER:-PT1H"))
        // The same one twice
        assertEquals(Reminder.HOUR to 0, reminder("TRIGGER:-PT60M", "TRIGGER:-PT1H"))
        assertEquals(Reminder.HOUR to 1, reminder("TRIGGER:soon", "TRIGGER:-PT1H"))
        assertEquals(Reminder.DAY to 1, reminder("TRIGGER:-PT10M", "TRIGGER:-PT1H", "TRIGGER:-P1D"))
        assertEquals(Reminder.NEVER to 1, reminder("TRIGGER:soon"))
        val whole = "DTSTART;VALUE=DATE:20270104"
        assertEquals(Reminder.START to 0, reminder("TRIGGER:PT9H", start = whole))
        assertEquals(Reminder.DAY to 0, reminder("TRIGGER:-PT15H", start = whole))
        assertEquals(Reminder.DAY to 1, reminder("TRIGGER:-P1D", start = whole))
    }

    @Test
    fun twoReminders() {
        fun both(vararg leads: String) = one("DTSTART:20270104T140000", *leads.flatMap { listOf("BEGIN:VALARM", "TRIGGER:-$it", "END:VALARM") }.toTypedArray()).events.single().event.reminders
        assertEquals(listOf(Reminder.DAY, Reminder.TEN_MINUTES), both("PT10M", "P1D"))
        // Of three the first and the last
        assertEquals(listOf(Reminder.DAY, Reminder.TEN_MINUTES), both("PT10M", "PT1H", "P1D"))
        assertEquals(listOf(Reminder.HOUR), both("PT1H", "PT50M"))
    }

    @Test
    fun forSomebodyElse() {
        val event = Event(
            4, "a", 1, "Choir", "School", "Folder", time("2027-01-04T14:00"), time("2027-01-04T15:00"), repeat = Repeat.WEEK, reminder = Reminder.DAY, second = Reminder.HOUR,
            skipped = setOf(day("2027-01-18")), saved = 5,
        )
        fun file(all: Boolean) = StringBuilder().also { writeIcs(it, listOf(shared(event.occurrenceOn(day("2027-01-11"))!!, all)), emptyList()) }.toString()
        assertTrue(listOf("VALARM", "CATEGORIES", "Work").none { it in file(true) + file(false) })
        val whole = read(file(true)).events.single().event
        assertEquals(event.copy(id = 0, calendar = 0, reminder = Reminder.NEVER, second = Reminder.NEVER, saved = 0), whole)
        val one = read(file(false)).events.single().event
        assertEquals(listOf("a/20270111", Repeat.NEVER, time("2027-01-11T14:00"), time("2027-01-11T15:00"), "Folder"), listOf(one.uid, one.repeat, one.start, one.end, one.note))
    }

    @Test
    fun namesOfFiles() {
        assertEquals("Café 12 5.ics", fileName(" Café: 12/5? "))
        assertEquals("event.ics", fileName("../.."))
        assertEquals("event.ics", fileName(""))
        assertEquals(44, fileName("a".repeat(500)).length)
        assertEquals("a".repeat(39) + ".ics", fileName("a".repeat(39) + "𠮷𠮷"))
    }

    // Other calendars leave out the months that don't have the day
    @Test
    fun missingDays() {
        fun days(start: String, rule: String, count: Int): List<String> {
            val file = one("DTSTART:$start", "RRULE:$rule")
            assertEquals(0, file.once)
            val event = file.events.single().event
            // And they stay left out in a backup
            assertEquals(event.copy(uid = "", calendar = 0), read(write(event)).events.single().event.copy(uid = ""))
            return event.occurrencesFrom(event.start.toLocalDate()).take(count).map { it.day.toString() }.toList()
        }
        assertEquals(listOf("2027-01-31", "2027-03-31", "2027-05-31"), days("20270131T140000", "FREQ=MONTHLY", 3))
        assertEquals(listOf("2027-01-30", "2027-03-30"), days("20270130T140000", "FREQ=MONTHLY;BYMONTHDAY=30", 2))
        assertEquals(listOf("2027-01-31", "2027-03-31", "2027-05-31"), days("20270131T140000", "FREQ=MONTHLY;COUNT=3", 9))
        assertEquals(listOf("2028-02-29", "2032-02-29"), days("20280229T140000", "FREQ=YEARLY", 2))
        // The last day of each month
        assertEquals(listOf("2027-01-31", "2027-02-28"), days("20270131T140000", "FREQ=MONTHLY;BYMONTHDAY=-1", 2))
        assertEquals(listOf("2027-01-31", "2028-01-31"), days("20270131T140000", "FREQ=YEARLY", 2))
    }

    // Google writes a changed day as an event with the same UID
    @Test
    fun changedDays() {
        val file = read(
            """
            BEGIN:VCALENDAR
            X-WR-CALNAME:Family
            BEGIN:VEVENT
            UID:lesson
            DTSTART:20270104T140000
            RRULE:FREQ=WEEKLY
            EXDATE:20270125T140000,20270201T140000
            CATEGORIES:School,Music
            END:VEVENT
            BEGIN:VEVENT
            UID:lesson
            RECURRENCE-ID:20270111T140000
            DTSTART:20270112T160000
            SUMMARY:Later
            END:VEVENT
            BEGIN:VEVENT
            UID:lesson
            RECURRENCE-ID:20270118T140000
            DTSTART:20270118T140000
            STATUS:CANCELLED
            END:VEVENT
            BEGIN:VTODO
            UID:task
            END:VTODO
            BEGIN:VEVENT
            UID:broken
            DTSTART:tomorrow
            END:VEVENT
            END:VCALENDAR
            """.trimIndent(),
        )
        assertEquals(listOf("lesson", "lesson/20270111"), file.events.map { it.event.uid })
        assertEquals(listOf("2027-01-11", "2027-01-18", "2027-01-25", "2027-02-01").map(::day).toSet(), file.events[0].event.skipped)
        assertEquals("Later", file.events[1].event.name)
        assertEquals(1, file.others)
        assertEquals(1, file.broken)
        // Key words are not calendars
        assertEquals(setOf<String?>("Family"), file.events.map { it.calendar }.toSet())
    }

    @Test
    fun twoChangedHoursOfOneDay() {
        val part = { hour: String -> "BEGIN:VEVENT\nUID:pill\nRECURRENCE-ID:20270104T${hour}0000\nDTSTART:20270104T${hour}3000\nEND:VEVENT\n" }
        val file = read("BEGIN:VCALENDAR\n" + part("08") + part("20") + "END:VCALENDAR")
        assertEquals(listOf("pill/20270104", "pill/20270104/20270104T200000"), file.events.map { it.event.uid })
    }

    @Test
    fun withoutNumbersTheSameFileStaysTheSame() {
        val text = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:A\nDTSTART:20270104T140000\nEND:VEVENT\nEND:VCALENDAR"
        assertEquals(read(text).events.single().event.uid, read(text).events.single().event.uid)
    }

    @Test
    fun otherFiles() {
        assertThrows(IOException::class.java) { read("Hello\nBEGIN:VCARD\nEND:VCARD") }
        assertThrows(IOException::class.java) { read("") }
        assertTrue(read("\uFEFFBEGIN:VCALENDAR\nEND:VCALENDAR").events.isEmpty())
    }
}
