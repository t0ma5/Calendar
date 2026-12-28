// Events as an .ics file, and back. Nothing here needs Android, except for the names of time zones that Outlook writes.
package calendar.app.data

import java.io.IOException
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

private val DateForm: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT)
private val TimeForm: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)

// Calendars have no place for the color in the standard. Fossify writes and reads this one.
private const val COLOR = "X-FOSSIFY-CATEGORY-COLOR"
private const val COLOR_OLD = "X-SMT-CATEGORY-COLOR"

// A line may have 75 bytes, then it goes on in the next one after a space
private const val LINE = 75

// ---- Writing ----

fun writeIcs(out: Appendable, events: List<Event>, calendars: List<EventCalendar>) {
    val byId = calendars.associateBy { it.id }
    out.put("BEGIN:VCALENDAR")
    out.put("VERSION:2.0")
    out.put("PRODID:-//Calendar//calendar.app//EN")
    out.put("CALSCALE:GREGORIAN")
    for (event in events) writeEvent(out, event, byId[event.calendar])
    out.put("END:VCALENDAR")
}

private fun writeEvent(out: Appendable, event: Event, calendar: EventCalendar?) {
    out.put("BEGIN:VEVENT")
    out.put("UID:" + escape(event.uid))
    // Not the time of writing: the backup sees by the file whether something changed
    out.put("DTSTAMP:" + TimeForm.format(Instant.ofEpochMilli(event.saved).atOffset(ZoneOffset.UTC)) + "Z")
    if (event.allDay) {
        out.put("DTSTART;VALUE=DATE:" + DateForm.format(event.start))
        // The first day after it
        out.put("DTEND;VALUE=DATE:" + DateForm.format(event.end.plusDays(1)))
    } else {
        out.put("DTSTART:" + TimeForm.format(event.start))
        out.put("DTEND:" + TimeForm.format(event.end))
    }
    rule(event)?.let { out.put("RRULE:$it") }
    for (day in event.skipped.sorted()) {
        out.put(if (event.allDay) "EXDATE;VALUE=DATE:" + DateForm.format(day) else "EXDATE:" + TimeForm.format(day.atTime(event.start.toLocalTime())))
    }
    out.put("SUMMARY:" + escape(event.name))
    if (event.place.isNotEmpty()) out.put("LOCATION:" + escape(event.place))
    if (event.note.isNotEmpty()) out.put("DESCRIPTION:" + escape(event.note))
    if (calendar != null) {
        out.put("CATEGORIES:" + escape(calendar.name))
        out.put("$COLOR:${calendar.color}")
    }
    for (reminder in event.reminders) {
        out.put("BEGIN:VALARM")
        out.put("ACTION:DISPLAY")
        out.put("DESCRIPTION:" + escape(event.name.ifEmpty { "Reminder" }))
        out.put("TRIGGER:" + if (event.allDay) (if (reminder == Reminder.DAY) "-PT15H" else "PT9H") else if (reminder == Reminder.START) "PT0M" else "-PT${reminder.minutes}M")
        out.put("END:VALARM")
    }
    out.put("END:VEVENT")
}

private fun rule(event: Event): String? {
    val day = event.start.dayOfMonth
    val text = when (event.repeat) {
        Repeat.NEVER -> return null
        Repeat.DAY -> "FREQ=DAILY"
        Repeat.WEEK -> "FREQ=WEEKLY" + (if (event.every > 1) ";INTERVAL=${event.every}" else "") +
            // To which week a Sunday belongs must be said when some weeks are left out
            if (event.days.size > 1) ";BYDAY=" + event.days.joinToString(",", transform = ::code) + (if (event.every > 1) ";WKST=MO" else "") else ""
        // Without the days other calendars would leave out the short months
        Repeat.MONTH -> "FREQ=MONTHLY" + if (day > 28) ";BYMONTHDAY=${lastDays(day)};BYSETPOS=-1" else ""
        Repeat.YEAR -> "FREQ=YEARLY" + if (day == 29 && event.start.monthValue == 2) ";BYMONTH=2;BYMONTHDAY=28,29;BYSETPOS=-1" else ""
    }
    val until = event.until ?: return text
    return text + ";UNTIL=" + if (event.allDay) DateForm.format(until) else TimeForm.format(until.atTime(23, 59, 59))
}

private fun lastDays(day: Int) = (28..day).joinToString(",")

private fun Appendable.put(line: String) {
    var length = 0
    var i = 0
    while (i < line.length) {
        val code = line.codePointAt(i)
        val size = if (code < 0x80) 1 else if (code < 0x800) 2 else if (code < 0x10000) 3 else 4
        if (length + size > LINE) {
            append("\r\n ")
            length = 1
        }
        append(line, i, i + Character.charCount(code))
        length += size
        i += Character.charCount(code)
    }
    append("\r\n")
}

private fun escape(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')
    .replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")

// ---- Reading ----

// once: events that repeat in a way this app doesn't know, so they come in once. reminders: events whose reminders are
// not the same any more. broken: events that can't be read. others: tasks and the like.
class IcsFile(val events: List<FromFile>, val once: Int, val reminders: Int, val broken: Int, val others: Int)

private class Line(val name: String, val params: Map<String, String>, val value: String)

// zone: null = as the clock says
private class Moment(val time: LocalDateTime, val isDate: Boolean, val zone: ZoneId?) {
    fun here(zone: ZoneId): LocalDateTime = if (this.zone == null) time else time.atZone(this.zone).withZoneSameInstant(zone).toLocalDateTime()
}

// One event with the lines in it. alarms: the lines of each reminder.
private class Block {
    val lines = ArrayList<Line>()
    val alarms = ArrayList<ArrayList<Line>>()

    fun first(name: String) = lines.firstOrNull { it.name == name }
    fun text(name: String, most: Int) = first(name)?.let { unescape(it.value).trim().take(most) }.orEmpty()
}

// The UID of one day that was changed and became an event of its own: that of the whole event and the day
fun partUid(whole: String, day: LocalDate) = whole + "/" + DateForm.format(day)

fun partOf(uid: String): Pair<String, LocalDate>? {
    val at = uid.lastIndexOf('/')
    if (at <= 0 || uid.length - at != 9) return null
    return try {
        uid.substring(0, at) to LocalDate.parse(uid.substring(at + 1), DateForm)
    } catch (_: DateTimeException) {
        null
    }
}

// here: the time zone of this phone. Throws an IOException if this is no calendar at all.
fun readIcs(lines: Sequence<String>, here: ZoneId): IcsFile {
    val blocks = ArrayList<Block>()
    var others = 0
    var isCalendar = false
    var calendarName: String? = null
    var block: Block? = null
    var alarm: ArrayList<Line>? = null
    // Names of the parts that are open, for example VCALENDAR, VEVENT, VALARM
    val open = ArrayList<String>()

    for (text in unfold(lines)) {
        val line = parse(text) ?: continue
        when (line.name) {
            "BEGIN" -> {
                val part = line.value.trim().uppercase(Locale.ROOT)
                open += part
                when (part) {
                    "VCALENDAR" -> isCalendar = true
                    "VEVENT" -> block = Block()
                    "VALARM" -> alarm = ArrayList()
                    "VTODO", "VJOURNAL" -> others++
                }
            }
            "END" -> {
                val part = line.value.trim().uppercase(Locale.ROOT)
                val at = open.lastIndexOf(part)
                if (at >= 0) while (open.size > at) open.removeAt(open.lastIndex)
                when (part) {
                    "VEVENT" -> {
                        block?.let { blocks += it }
                        block = null
                    }
                    "VALARM" -> {
                        alarm?.let { block?.alarms?.add(it) }
                        alarm = null
                    }
                }
            }
            else -> when (open.lastOrNull()) {
                "VEVENT" -> block?.lines?.add(line)
                "VALARM" -> alarm?.add(line)
                "VCALENDAR" -> if (line.name == "X-WR-CALNAME") calendarName = unescape(line.value).trim().take(MOST_NAME).ifEmpty { null }
            }
        }
    }
    if (!isCalendar) throw IOException("This is no calendar")

    var once = 0
    var reminders = 0
    var broken = 0
    val events = LinkedHashMap<String, FromFile>()
    // Days of a repeating event that were changed or cancelled: they are in the file as events of their own
    val changed = HashMap<String, MutableSet<LocalDate>>()
    for (now in blocks) {
        try {
            val uid = now.text("UID", MOST_NAME)
            val instead = now.first("RECURRENCE-ID")?.let { moment(it) }
            if (instead != null && uid.isNotEmpty()) changed.getOrPut(uid) { HashSet() } += instead.here(here).toLocalDate()
            if (now.first("STATUS")?.value.equals("CANCELLED", ignoreCase = true)) continue
            val read = event(now, here)
            if (read.isOnce) once++
            if (read.isReminderChanged) reminders++
            val first = when {
                // The same file must give the same again
                uid.isEmpty() -> UUID.nameUUIDFromBytes("${read.event.name}\n${read.event.place}\n${read.event.start}\n${read.event.end}".toByteArray()).toString()
                instead != null -> partUid(uid, instead.here(here).toLocalDate())
                else -> uid
            }
            // Two changed hours of one day
            val key = if (instead != null && first in events) first + "/" + now.first("RECURRENCE-ID")!!.value else first
            val color = (now.first(COLOR) ?: now.first(COLOR_OLD))?.value?.trim()?.toIntOrNull()
            // Categories of other calendars are key words, there can be any number of them
            val name = if (color != null) now.first("CATEGORIES")?.let { firstPart(it.value) }?.trim()?.take(MOST_NAME)?.ifEmpty { null } else null
            events[key] = FromFile(read.event.copy(uid = key), name ?: calendarName, color?.let { it or 0xFF000000.toInt() }.takeIf { name != null })
        } catch (_: Exception) {
            // Whatever is wrong in there, the other events can still be read
            broken++
        }
    }
    val all = events.map { (uid, one) ->
        val days = changed[uid]
        if (days == null || one.event.repeat == Repeat.NEVER) one else FromFile(one.event.copy(skipped = one.event.skipped + days), one.calendar, one.color)
    }.filter { it.event.hasAny }
    return IcsFile(all, once, reminders, broken, others)
}

private class ReadEvent(val event: Event, val isOnce: Boolean, val isReminderChanged: Boolean)

private fun event(block: Block, here: ZoneId): ReadEvent {
    val from = moment(block.first("DTSTART") ?: throw IOException("No start"))
    val allDay = from.isDate
    val start = from.here(here).truncatedTo(ChronoUnit.MINUTES)
    val until = block.first("DTEND")?.let { moment(it) }
    val length = block.first("DURATION")?.let { seconds(it.value) }
    val end = when {
        // In the file it is the first day after the event
        until != null && allDay -> until.here(here).toLocalDate().minusDays(1).atStartOfDay()
        until != null -> until.here(here).truncatedTo(ChronoUnit.MINUTES)
        length != null && allDay -> start.plusDays(length / DAY_SECONDS - 1)
        length != null -> start.plusSeconds(length).truncatedTo(ChronoUnit.MINUTES)
        else -> start
    }
    var event = Event(
        name = block.text("SUMMARY", MOST_NAME),
        place = block.text("LOCATION", MOST_NAME),
        note = block.text("DESCRIPTION", MOST_NOTE),
        start = start,
        end = maxOf(start, end),
        allDay = allDay,
    )

    var isOnce = block.lines.any { it.name == "RDATE" }
    val rules = block.lines.filter { it.name == "RRULE" }
    if (rules.isNotEmpty() && !isOnce) {
        val isFossify = block.first(COLOR) != null || block.first(COLOR_OLD) != null
        val repeating = if (rules.size == 1) repeating(event, rules[0].value, from.time, here, isFossify) else null
        if (repeating == null || !repeating.canRepeat) {
            isOnce = true
        } else {
            val skipped = block.lines.filter { it.name == "EXDATE" }.flatMap { line ->
                line.value.split(',').filter { it.isNotBlank() }.map { moment(Line(line.name, line.params, it)).here(here).toLocalDate() }
            }
            event = repeating.copy(skipped = repeating.skipped + skipped)
        }
    }

    val minutes = ChronoUnit.MINUTES.between(event.start, if (allDay) event.end.plusDays(1) else event.end)
    val leads = block.alarms.map { lead(it, from, minutes, here) }
    val nearest = leads.filterNotNull().map { nearest(it, allDay) }.distinct().sortedByDescending { it.minutes }
    val isSame = nearest.size <= 2 && leads.all { it != null && it == lead(nearest(it, allDay), allDay) }
    // Of more than two the first and the last one
    val second = if (nearest.size > 1) nearest.last() else Reminder.NEVER
    return ReadEvent(event.copy(reminder = nearest.firstOrNull() ?: Reminder.NEVER, second = second), isOnce, !isSame)
}

// How many minutes before the start it is. For a whole day that is midnight: 9:00 on the day is 9 hours after it.
private fun lead(reminder: Reminder, allDay: Boolean): Long? = if (!allDay) reminder.minutes else if (reminder == Reminder.START) -9 * 60L else 15 * 60L

private fun nearest(lead: Long, allDay: Boolean): Reminder = when {
    allDay -> if (lead <= 0) Reminder.START else Reminder.DAY
    // Between two of them the earlier one: too early is better than too late
    else -> Reminder.entries.filter { it.minutes != null }.sortedByDescending { it.minutes }.minBy { abs(it.minutes!! - lead) }
}

// ---- Sharing ----

// For somebody else: without the calendar and the reminders, which are only for me. all: all days of an event that repeats.
fun shared(one: Occurrence, all: Boolean): Event {
    val event = one.event
    // If that one has the whole event already, this day takes the place of the one in there
    val what = if (all || event.repeat == Repeat.NEVER) event else one.alone().copy(uid = partUid(event.uid, one.day), saved = event.saved)
    return what.copy(reminder = Reminder.NEVER, second = Reminder.NEVER)
}

// The name of the event, without what can't be in the name of a file
fun fileName(name: String): String = name.replace(Regex("[^\\p{L}\\p{M}\\p{N}_-]+"), " ").trim().take(40)
    // Not half of a letter that needs two places
    .dropLastWhile { it.isHighSurrogate() }.trim().ifEmpty { "event" } + ".ics"

// A rule that another app gave without a file, for an event with the time of this phone. null: this app has no such repeat.
fun withRule(event: Event, rule: String, here: ZoneId): Event? = try {
    repeating(event, rule.trim().removePrefix("RRULE:"), event.start, here, false)?.takeIf { it.canRepeat }
} catch (_: Exception) {
    null
}

// More weeks than that are no mistake of ours
private const val MOST_WEEKS = 99

// null: this app has no such repeat. day: the start as it is in the file, in its own time zone.
// isFossify: the time is in UTC, but the days of the week are those of the phone.
private fun repeating(event: Event, text: String, day: LocalDateTime, here: ZoneId, isFossify: Boolean): Event? {
    val parts = text.trim().uppercase(Locale.ROOT).split(';').filter { it.isNotBlank() }.associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }
    if (!setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "WKST", "BYDAY", "BYMONTHDAY", "BYMONTH", "BYSETPOS").containsAll(parts.keys)) return null
    val every = (parts["INTERVAL"] ?: "1").toIntOrNull()?.takeIf { it in 1..MOST_WEEKS } ?: return null
    if (every > 1 && parts["FREQ"] != "WEEKLY") return null
    val weekday = parts["BYDAY"]
    val monthDay = parts["BYMONTHDAY"]
    val month = parts["BYMONTH"]
    val position = parts["BYSETPOS"]
    // In the time of this phone it can be the day before or after
    val shift = ChronoUnit.DAYS.between(day.toLocalDate(), event.start.toLocalDate())
    val listed = weekday?.split(',')?.map { name -> DayOfWeek.entries.firstOrNull { code(it) == name.trim() } ?: return null }?.toSet()
    // Are the days those of the file, or already those of this phone?
    val isInFile = listed != null && day.dayOfWeek in listed && !(isFossify && event.start.dayOfWeek in listed)
    // null: it doesn't begin on one of its days
    val days = when {
        listed == null -> setOf(event.start.dayOfWeek)
        isInFile -> listed.map { it.plus(shift) }.toSet()
        event.start.dayOfWeek in listed -> listed
        else -> null
    }
    // Here weeks begin on Monday. That is the same if no day would come into another week.
    val weekStart = (DayOfWeek.entries.firstOrNull { code(it) == parts["WKST"] } ?: DayOfWeek.MONDAY).plus(if (isInFile) shift else 0)
    val isWeekly = days != null && (every == 1 || days.all { it < weekStart } || days.all { it >= weekStart })
    val number = if (monthDay == event.start.dayOfMonth.toString()) event.start.dayOfMonth else day.dayOfMonth
    val isMonthDay = when {
        position != null -> position == "-1" && number > 28 && monthDay == lastDays(number)
        monthDay == null || monthDay == number.toString() -> true
        else -> monthDay == "-1" && number == 31
    }
    val isMonth = month == null || month == day.monthValue.toString() || month == event.start.monthValue.toString()
    val repeat = when (parts["FREQ"]) {
        // "Every day, but only from Monday to Friday"
        "DAILY" -> (if (weekday == null) Repeat.DAY else Repeat.WEEK).takeIf { isWeekly && monthDay == null && month == null && position == null }
        "WEEKLY" -> Repeat.WEEK.takeIf { isWeekly && monthDay == null && month == null && position == null }
        "MONTHLY" -> Repeat.MONTH.takeIf { weekday == null && month == null && isMonthDay }
        "YEARLY" -> Repeat.YEAR.takeIf { weekday == null && isMonth && isMonthDay }
        else -> null
    } ?: return null
    val new = event.copy(repeat = repeat, every = every, weekdays = if (repeat == Repeat.WEEK && days != null && days.size > 1) days else emptySet())
    // In other calendars "every month on the 31st" leaves out the short months, and the 29th of February comes every four
    // years. Here it would be the last day of those months, so they are left out one by one.
    val base = if (number == event.start.dayOfMonth) event.start else day
    val isStrict = (repeat == Repeat.MONTH || repeat == Repeat.YEAR) && position == null && monthDay != "-1"
    fun isMissing(count: Long) = isStrict && base.plus(count, repeat.unit!!).dayOfMonth != base.dayOfMonth
    val last = when {
        parts["UNTIL"] != null -> {
            val end = moment(Line("UNTIL", emptyMap(), parts["UNTIL"]!!))
            val time = end.here(here)
            // On its last day it must begin before the time that is given
            if (end.isDate || event.allDay || event.start.toLocalTime() <= time.toLocalTime()) time.toLocalDate() else time.toLocalDate().minusDays(1)
        }
        parts["COUNT"] != null -> {
            val count = parts["COUNT"]!!.toLong()
            if (count < 1) return null
            // More than that is as good as for ever
            if (count > 10_000) null else generateSequence(0L) { it + 1 }.filterNot(::isMissing).elementAt(count.toInt() - 1).let { new.startOf(it).toLocalDate() }.takeIf { it <= LastDay }
        }
        else -> null
    }
    // Some calendars write an end before the start, and mean that it doesn't repeat
    if (last != null && last < event.start.toLocalDate()) return event
    val missing = if (!isStrict || base.dayOfMonth <= 28) emptySet() else generateSequence(1L) { it + 1 }.takeWhile { new.startOf(it).toLocalDate() <= (last ?: LastDay) }
        .filter(::isMissing).map { new.startOf(it).toLocalDate() }.toSet()
    return new.copy(until = last, skipped = missing)
}

private fun code(day: DayOfWeek) = day.name.take(2)

// How many minutes before the start it rings. length: of the event, in minutes. null: that can't be read.
private fun lead(alarm: List<Line>, start: Moment, length: Long, here: ZoneId): Long? = try {
    val trigger = alarm.first { it.name == "TRIGGER" }
    if (trigger.params["VALUE"].equals("DATE-TIME", ignoreCase = true)) {
        ChronoUnit.MINUTES.between(moment(trigger).here(here), start.here(here))
    } else {
        val before = -seconds(trigger.value) / 60
        if (trigger.params["RELATED"].equals("END", ignoreCase = true)) before - length else before
    }
} catch (_: Exception) {
    null
}

private const val DAY_SECONDS = 24 * 60 * 60L

private val DurationForm = Regex("([+-])?P(?:(\\d{1,6})W)?(?:(\\d{1,6})D)?(?:T(?:(\\d{1,8})H)?(?:(\\d{1,8})M)?(?:(\\d{1,9})S)?)?")

private fun seconds(text: String): Long {
    val parts = DurationForm.matchEntire(text.trim().uppercase(Locale.ROOT))?.groupValues ?: throw IOException("No duration: $text")
    fun number(i: Int) = parts[i].ifEmpty { "0" }.toLong()
    val all = (number(2) * 7 + number(3)) * DAY_SECONDS + number(4) * 3600 + number(5) * 60 + number(6)
    return if (parts[1] == "-") -all else all
}

private fun moment(line: Line): Moment {
    val text = line.value.trim()
    if (text.length == 8) return Moment(LocalDate.parse(text, DateForm).atStartOfDay(), true, null)
    val isUtc = text.endsWith("Z", ignoreCase = true)
    val time = LocalDateTime.parse(text.dropLast(if (isUtc) 1 else 0), TimeForm)
    // Only the day counts, whatever time is written with it
    if (line.params["VALUE"].equals("DATE", ignoreCase = true)) return Moment(time.toLocalDate().atTime(LocalTime.MIDNIGHT), true, null)
    return Moment(time, false, if (isUtc) ZoneOffset.UTC else line.params["TZID"]?.let(::zone))
}

// null: nobody knows this zone, so the time is taken as it is written
private fun zone(name: String): ZoneId? {
    val clean = name.trim().trimStart('/')
    // Some write "/mozilla.org/20050126_1/Europe/Helsinki"
    val names = listOf(clean, clean.split('/').takeLast(2).joinToString("/"))
    for (one in names) {
        try {
            return ZoneId.of(one)
        } catch (_: DateTimeException) {
            // The next one
        }
    }
    return try {
        // Outlook: "FLE Standard Time"
        android.icu.util.TimeZone.getIDForWindowsID(clean, "001")?.let { ZoneId.of(it) }
    } catch (_: Exception) {
        null
    }
}

// Lines that were broken because they were too long are put together again
private fun unfold(lines: Sequence<String>): Sequence<String> = sequence {
    var now: StringBuilder? = null
    for (line in lines) {
        if (line.startsWith(' ') || line.startsWith('\t')) {
            now?.append(line, 1, line.length)
        } else {
            now?.let { yield(it.toString()) }
            now = StringBuilder(line.removePrefix("\uFEFF"))
        }
    }
    now?.let { yield(it.toString()) }
}

// "DTSTART;TZID=Europe/Helsinki:20261227T140000". Between quotes : and ; mean nothing.
private fun parse(text: String): Line? {
    var quoted = false
    var colon = -1
    val cuts = ArrayList<Int>()
    for (i in text.indices) {
        val c = text[i]
        if (c == '"') quoted = !quoted
        if (quoted) continue
        if (c == ';') cuts += i
        if (c == ':') {
            colon = i
            break
        }
    }
    if (colon < 0) return null
    val ends = cuts + colon
    val params = cuts.indices.associate { i ->
        val param = text.substring(cuts[i] + 1, ends[i + 1])
        param.substringBefore('=').trim().uppercase(Locale.ROOT) to param.substringAfter('=', "").trim().trim('"')
    }
    return Line(text.substring(0, ends[0]).trim().uppercase(Locale.ROOT), params, text.substring(colon + 1))
}

private fun unescape(text: String): String {
    if ('\\' !in text) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        if (c != '\\' || i == text.length) {
            out.append(c)
            continue
        }
        val next = text[i++]
        out.append(if (next == 'n' || next == 'N') '\n' else next)
    }
    return out.toString()
}

// Of "Work,Home" the first
private fun firstPart(text: String): String {
    var i = 0
    while (i < text.length && text[i] != ',') i += if (text[i] == '\\') 2 else 1
    return unescape(text.substring(0, minOf(i, text.length)))
}
