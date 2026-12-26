// What an event is, on which days it comes, and when it reminds. Nothing here needs Android.
package calendar.app.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class EventCalendar(val id: Long, val name: String, val color: Int, val isShown: Boolean = true)

enum class Repeat(val unit: ChronoUnit?) {
    NEVER(null),
    DAY(ChronoUnit.DAYS),
    WEEK(ChronoUnit.WEEKS),
    MONTH(ChronoUnit.MONTHS),
    YEAR(ChronoUnit.YEARS),
}

// minutes: before the start. Events of a whole day only know START (at 9:00 on the day) and DAY (at 9:00 the day before).
enum class Reminder(val minutes: Long?) {
    NEVER(null),
    START(0),
    TEN_MINUTES(10),
    HOUR(60),
    DAY(1_440),
    ;

    fun fitting(allDay: Boolean) = if (allDay && (this == TEN_MINUTES || this == HOUR)) START else this

    companion object {
        fun choices(allDay: Boolean) = if (allDay) listOf(NEVER, START, DAY) else entries
    }
}

val MorningTime: LocalTime = LocalTime.of(9, 0)

// The calendar can be turned from the first to the last of these days
val FirstDay: LocalDate = LocalDate.of(1900, 1, 1)
val LastDay: LocalDate = LocalDate.of(2199, 12, 31)

// Longer texts could not be read from the database again, or not be kept when Android stops the app
const val MOST_NAME = 1_000
const val MOST_NOTE = 100_000

// Times are what the clock says, without a time zone.
// start, end: an event of whole days has them at 0:00 of the first and of the last day.
// until: the last day on which it may begin again. skipped: the days on which it would begin, but doesn't.
// saved: when it was typed or restored, in milliseconds. It never reminds of what was over by then.
data class Event(
    val id: Long = 0,
    val uid: String = "",
    val calendar: Long = 0,
    val name: String = "",
    val place: String = "",
    val note: String = "",
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean = false,
    val repeat: Repeat = Repeat.NEVER,
    val until: LocalDate? = null,
    val skipped: Set<LocalDate> = emptySet(),
    val reminder: Reminder = Reminder.NEVER,
    val saved: Long = 0,
) {
    // Always counted from the first one: the 31st of January, the 28th of February, the 31st of March
    fun startOf(number: Long): LocalDateTime = if (repeat.unit == null) start else start.plus(number, repeat.unit)

    // It must be over before it comes again
    val canRepeat: Boolean
        get() = repeat == Repeat.NEVER || if (allDay) end < startOf(1) else end <= startOf(1)

    // Without what has no meaning for this kind of event
    fun tidy(): Event {
        val day = if (allDay) copy(start = start.toLocalDate().atStartOfDay(), end = end.toLocalDate().atStartOfDay()) else this
        return day.copy(
            reminder = reminder.fitting(allDay),
            until = until.takeIf { repeat != Repeat.NEVER },
            skipped = if (repeat == Repeat.NEVER) emptySet() else skipped,
        )
    }

    fun withAllDay(isOn: Boolean): Event {
        if (isOn) {
            // An evening until midnight is one day, not two
            val last = if (end > start) Occurrence(this, start).lastDay else start.toLocalDate()
            return copy(allDay = true, start = start.toLocalDate().atStartOfDay(), end = last.atStartOfDay())
        }
        // The times are not kept: an hour in the morning is a good guess
        return copy(allDay = false, start = start.toLocalDate().atTime(MorningTime), end = end.toLocalDate().atTime(MorningTime.plusHours(1)))
    }

    // In order, beginning with the first one that isn't over before this day. Without "until" it never ends.
    fun occurrencesFrom(day: LocalDate): Sequence<Occurrence> = sequence {
        val first = start.toLocalDate()
        val length = ChronoUnit.DAYS.between(first, Occurrence(this@Event, start).lastDay)
        // One less, as a short month can count as not yet full
        var number = if (repeat.unit == null) 0L else (repeat.unit.between(first, day.minusDays(length)) - 1).coerceAtLeast(0)
        while (true) {
            val one = Occurrence(this@Event, startOf(number))
            if (until != null && one.day > until) break
            if (one.day !in skipped && one.lastDay >= day) yield(one)
            if (repeat == Repeat.NEVER) break
            number++
        }
    }

    // The one that begins on this day
    fun occurrenceOn(day: LocalDate): Occurrence? = occurrencesFrom(day).takeWhile { it.day <= day }.firstOrNull { it.day == day }

    // Which one begins on this day, also if it is skipped
    fun numberOf(day: LocalDate): Long? {
        if (repeat.unit == null) return if (start.toLocalDate() == day) 0 else null
        val near = repeat.unit.between(start.toLocalDate(), day)
        return (near - 1..near + 1).firstOrNull { it >= 0 && startOf(it).toLocalDate() == day }
    }

    // false: every day of it was left out
    val hasAny: Boolean get() = occurrencesFrom(start.toLocalDate()).any()

    // For the search: the next one, or if all are over the last one
    fun nearest(today: LocalDate): Occurrence? {
        occurrencesFrom(today).firstOrNull()?.let { return it }
        if (repeat.unit == null) return Occurrence(this, start)
        var number = repeat.unit.between(start.toLocalDate(), until ?: today) + 1
        while (number >= 0) {
            val one = Occurrence(this, startOf(number))
            if (one.day !in skipped && (until == null || one.day <= until)) return one
            number--
        }
        return null
    }
}

// An event on one of its days
data class Occurrence(val event: Event, val start: LocalDateTime) {
    val end: LocalDateTime get() = start.plus(Duration.between(event.start, event.end))
    val day: LocalDate get() = start.toLocalDate()

    // What ends at midnight is not on the next day
    val lastDay: LocalDate
        get() {
            val end = end
            return if (!event.allDay && end > start && end.toLocalTime() == LocalTime.MIDNIGHT) end.toLocalDate().minusDays(1) else end.toLocalDate()
        }

    // The moment when it is over
    val over: LocalDateTime get() = if (event.allDay) end.toLocalDate().plusDays(1).atStartOfDay() else end

    // In the week it stands above the hours
    val isLong: Boolean get() = event.allDay || end >= start.plusDays(1)

    val remindAt: LocalDateTime?
        get() {
            val minutes = event.reminder.minutes ?: return null
            return if (event.allDay) day.atTime(MorningTime).minusMinutes(minutes) else start.minusMinutes(minutes)
        }
}

val DayOrder: Comparator<Occurrence> = compareBy<Occurrence> { !it.isLong }.thenBy { it.start }.thenBy { it.event.name }.thenBy { it.event.id }

// What happens on each of these days. Days without anything are missing.
fun daysOf(events: List<Event>, from: LocalDate, to: LocalDate): Map<LocalDate, List<Occurrence>> {
    val days = HashMap<LocalDate, MutableList<Occurrence>>()
    for (event in events) {
        // Most events are over or not here yet
        if (event.start.toLocalDate() > to) continue
        for (one in event.occurrencesFrom(from)) {
            if (one.day > to) break
            var day = maxOf(one.day, from)
            val last = minOf(one.lastDay, to)
            while (day <= last) {
                days.getOrPut(day) { ArrayList() } += one
                day = day.plusDays(1)
            }
        }
    }
    for (day in days.values) day.sortWith(DayOrder)
    return days
}

// The same event with what was changed on one of its days, for all its days.
// shown: the day that was edited, as it was. edited: how it is now.
fun changeAll(event: Event, shown: Occurrence, edited: Event): Event {
    if (event.repeat == Repeat.NEVER || edited.repeat == Repeat.NEVER) return edited.tidy()
    val moved = when {
        edited.start.toLocalDate() == shown.day -> event.start.toLocalDate()
        // From the 28th of February to the 27th: all others are on the 27th too, not a day earlier than before
        edited.repeat == event.repeat && event.repeat == Repeat.MONTH -> onDay(
            YearMonth.from(event.start).plusMonths(ChronoUnit.MONTHS.between(YearMonth.from(shown.day), YearMonth.from(edited.start))),
            edited.start.dayOfMonth,
        )
        edited.repeat == event.repeat && event.repeat == Repeat.YEAR ->
            onDay(YearMonth.of(event.start.year + edited.start.year - shown.day.year, edited.start.month), edited.start.dayOfMonth)
        else -> event.start.toLocalDate().plusDays(ChronoUnit.DAYS.between(shown.day, edited.start.toLocalDate()))
    }
    val start = moved.atTime(edited.start.toLocalTime())
    val new = edited.copy(start = start, end = start.plus(Duration.between(edited.start, edited.end)))
    // The days that were left out move along. But not the short months that a file left out: on another day they are there.
    val short = if (new.start.dayOfMonth == event.start.dayOfMonth) emptySet() else event.leftOutMonths()
    val skipped = if (edited.repeat != event.repeat) emptySet() else (event.skipped - short).mapNotNull { event.numberOf(it) }.map { new.startOf(it).toLocalDate() }.toSet()
    return new.copy(skipped = skipped).tidy()
}

// Every month on the 31st, but not on the 28th of February or the 30th of April: that comes from files of other calendars.
// If one of them is still there, the others were deleted by hand and stay so.
private fun Event.leftOutMonths(): Set<LocalDate> {
    fun isShort(number: Long) = startOf(number).dayOfMonth != start.dayOfMonth
    // Four years have every kind of month, and a leap day
    val some = (1L..48L).filter(::isShort).map { startOf(it).toLocalDate() }.filter { until == null || it <= until }
    if (some.isEmpty() || !skipped.containsAll(some)) return emptySet()
    return skipped.filter { day -> numberOf(day)?.let(::isShort) == true }.toSet()
}

private fun onDay(month: YearMonth, day: Int): LocalDate = month.atDay(minOf(day, month.lengthOfMonth()))

// A reminder at its moment, in milliseconds
class Ring(val occurrence: Occurrence, val at: Long)

// One that was late, because the phone was off or asleep, still comes for this long after the end of the event
private const val GRACE = 60 * 60 * 1000L

private fun LocalDateTime.millis(zone: ZoneId) = atZone(zone).toInstant().toEpochMilli()

private fun Event.ringsFrom(moment: Long, zone: ZoneId): Sequence<Ring> {
    if (reminder == Reminder.NEVER) return emptySequence()
    // A day earlier: the clocks may have changed
    val day = Instant.ofEpochMilli(moment).atZone(zone).toLocalDate().minusDays(1)
    return occurrencesFrom(day).map { Ring(it, it.remindAt!!.millis(zone)) }
}

fun nextRing(events: List<Event>, after: Long, zone: ZoneId): Ring? =
    events.mapNotNull { event -> event.ringsFrom(after, zone).firstOrNull { it.at > after } }.minByOrNull { it.at }

// What should have rung after "last" and up to now. Of an event that repeats only the newest.
fun dueRings(events: List<Event>, last: Long, now: Long, zone: ZoneId): List<Ring> = events.mapNotNull { event ->
    // If the clock was set back, "saved" lies in the future and says nothing
    val after = if (event.saved <= now) maxOf(last, event.saved) else last
    event.ringsFrom(after, zone).takeWhile { it.at <= now }
        .lastOrNull { it.at > after && now < maxOf(it.occurrence.over.millis(zone), it.at) + GRACE }
}.sortedBy { it.at }

fun partsOf(words: String): List<String> = words.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

// Where the parts are in a text, in order. What touches or overlaps is one.
fun marks(text: String, parts: List<String>): List<IntRange> {
    val all = parts.flatMap { part ->
        generateSequence(text.indexOf(part, ignoreCase = true)) { text.indexOf(part, it + part.length, ignoreCase = true) }
            .takeWhile { it >= 0 }.map { it until it + part.length }
    }.sortedBy { it.first }
    val joined = ArrayList<IntRange>()
    for (one in all) {
        val last = joined.lastOrNull()
        if (last != null && one.first <= last.last + 1) joined[joined.lastIndex] = last.first..maxOf(last.last, one.last) else joined += one
    }
    return joined
}

// The piece of the note with a part that neither the name nor the place has
fun excerpt(event: Event, parts: List<String>): String? {
    val hidden = parts.filter { !event.name.contains(it, ignoreCase = true) && !event.place.contains(it, ignoreCase = true) }
    val note = event.note.replace(Regex("\\s+"), " ").trim()
    val at = marks(note, hidden).firstOrNull()?.first ?: return null
    if (at <= BEFORE) return note.take(EXCERPT)
    // From the start of a word, or from the part itself in a very long word
    val space = note.indexOf(' ', at - BEFORE)
    return "…" + note.substring(if (space in 0 until at) space + 1 else at).take(EXCERPT)
}

private const val BEFORE = 20
private const val EXCERPT = 300

// Every word must be somewhere in the event
fun search(events: List<Event>, words: String, today: LocalDate): List<Occurrence> {
    val parts = partsOf(words)
    if (parts.isEmpty()) return emptyList()
    val found = events.filter { event ->
        val text = listOf(event.name, event.place, event.note).joinToString("\n").lowercase()
        parts.all { it in text }
    }.mapNotNull { it.nearest(today) }
    // What comes next is first, then what is over, the newest first
    val (coming, over) = found.partition { it.lastDay >= today }
    return coming.sortedBy { it.start } + over.sortedByDescending { it.start }
}
