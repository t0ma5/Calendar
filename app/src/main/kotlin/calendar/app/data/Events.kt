// What an event is, on which days it comes, and when it reminds. Nothing here needs Android.
package calendar.app.data

import java.time.DayOfWeek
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
    HALF_HOUR(30),
    HOUR(60),
    DAY(1_440),
    ;

    fun fitting(allDay: Boolean) = if (allDay && this != NEVER && this != DAY) START else this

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
// every, weekdays: only for weeks. "Every 2 weeks on Monday and Thursday" is 2 and both days. No weekdays: that of the start.
// reminder, second: with two of them the one that rings first is the first, see "tidy".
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
    val every: Int = 1,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val second: Reminder = Reminder.NEVER,
) {
    // Those that ring, the first one first
    val reminders: List<Reminder>
        get() = listOf(reminder, second).map { it.fitting(allDay) }.filter { it != Reminder.NEVER }.distinct().sortedByDescending { it.minutes }

    // The days of the week on which it comes, from Monday on. Empty if it doesn't repeat by weeks.
    val days: List<DayOfWeek> = if (repeat == Repeat.WEEK) (weekdays + start.dayOfWeek).sorted() else emptyList()

    // Always counted from the first one: the 31st of January, the 28th of February, the 31st of March
    fun startOf(number: Long): LocalDateTime {
        val unit = repeat.unit ?: return start
        if (repeat != Repeat.WEEK) return start.plus(number, unit)
        val at = days.indexOf(start.dayOfWeek) + number
        val day = days[Math.floorMod(at, days.size.toLong()).toInt()]
        return start.plusDays(Math.floorDiv(at, days.size.toLong()) * every * WEEK_DAYS + day.value - start.dayOfWeek.value)
    }

    // The last one that begins on this day or before. For months it can be one too few, as a short month can count as not
    // yet full. Less than 0: before the first one.
    private fun numberUntil(day: LocalDate): Long {
        val unit = repeat.unit ?: return 0
        val first = start.toLocalDate()
        if (repeat != Repeat.WEEK) return unit.between(first, day)
        val weeks = weeksBetween(first, day)
        val inWeek = if (Math.floorMod(weeks, every.toLong()) == 0L) days.count { it <= day.dayOfWeek } else days.size
        return Math.floorDiv(weeks, every.toLong()) * days.size + inWeek - 1 - days.indexOf(start.dayOfWeek)
    }

    // It must be over before it comes again. From Monday to Thursday is longer than from Thursday to Friday.
    val canRepeat: Boolean
        get() {
            if (repeat == Repeat.NEVER) return true
            val length = Duration.between(start, end)
            return (0L until maxOf(1, days.size)).all {
                val over = startOf(it).plus(length)
                if (allDay) over < startOf(it + 1) else over <= startOf(it + 1)
            }
        }

    // What an event from before can fill in. A place that was typed stays, and so does a calendar that was chosen.
    fun named(like: Event, isPlaceTyped: Boolean, isCalendarChosen: Boolean) =
        copy(name = like.name.trim(), place = if (isPlaceTyped) place else like.place, calendar = if (isCalendarChosen) calendar else like.calendar)

    // Without what has no meaning for this kind of event
    fun tidy(): Event {
        val day = if (allDay) copy(start = start.toLocalDate().atStartOfDay(), end = end.toLocalDate().atStartOfDay()) else this
        return day.copy(
            every = if (repeat == Repeat.WEEK) maxOf(1, every) else 1,
            weekdays = if (days.size > 1) days.toSet() else emptySet(),
            reminder = reminders.getOrElse(0) { Reminder.NEVER },
            second = reminders.getOrElse(1) { Reminder.NEVER },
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

    // It begins at another time and stays as long as it is. On another day of the week that day takes the place of the old one.
    fun startingAt(new: LocalDateTime): Event = copy(
        start = new, end = new.plus(Duration.between(start, end)),
        weekdays = if (weekdays.isEmpty() || new.dayOfWeek in weekdays) weekdays else weekdays - start.dayOfWeek + new.dayOfWeek,
    )

    // It comes on these days of the week. If the day it begins on is not among them, it begins on another one: a new event
    // later, one that is there already in the same week, so the others don't move.
    // now: the day that was chosen for it, so it is back there when its day of the week is turned off and on again.
    fun onDays(chosen: Set<DayOfWeek>, now: LocalDate = start.toLocalDate()): Event {
        if (chosen.isEmpty()) return this
        val day = when {
            now.dayOfWeek in chosen -> now
            id == 0L -> (1L..WEEK_DAYS).map { now.plusDays(it) }.first { it.dayOfWeek in chosen }
            else -> (0L until WEEK_DAYS).map { monday(now).plusDays(it) }.filter { it.dayOfWeek in chosen }.let { days -> days.firstOrNull { it > now } ?: days.last() }
        }
        val new = day.atTime(start.toLocalTime())
        return copy(start = new, end = new.plus(Duration.between(start, end)), weekdays = if (chosen.size > 1) chosen else emptySet())
    }

    // In order, beginning with the first one that isn't over before this day. Without "until" it never ends.
    fun occurrencesFrom(day: LocalDate): Sequence<Occurrence> = sequence {
        val first = start.toLocalDate()
        val length = ChronoUnit.DAYS.between(first, Occurrence(this@Event, start).lastDay)
        var number = (numberUntil(day.minusDays(length)) - 1).coerceAtLeast(0)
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
        val near = numberUntil(day)
        return (near - 1..near + 1).firstOrNull { it >= 0 && startOf(it).toLocalDate() == day }
    }

    // false: every day of it was left out
    val hasAny: Boolean get() = occurrencesFrom(start.toLocalDate()).any()

    // For the search: the next one, or if all are over the last one
    fun nearest(today: LocalDate): Occurrence? {
        occurrencesFrom(today).firstOrNull()?.let { return it }
        if (repeat == Repeat.NEVER) return Occurrence(this, start)
        var number = numberUntil(until ?: today) + 1
        while (number >= 0) {
            val one = Occurrence(this, startOf(number))
            if (one.day !in skipped && (until == null || one.day <= until)) return one
            number--
        }
        return null
    }
}

private const val WEEK_DAYS = 7L

private fun monday(day: LocalDate): LocalDate = day.minusDays(day.dayOfWeek.value - 1L)

// Weeks begin on Monday here, whatever the calendar shows: with "every 2 weeks" it matters to which one a Sunday belongs
private fun weeksBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.WEEKS.between(monday(from), monday(to))

// "14" is Monday and Thursday: so they are kept in the database, and while Android has stopped the app
fun textOf(days: Set<DayOfWeek>): String = days.sorted().joinToString("") { it.value.toString() }
fun weekdaysOf(text: String): Set<DayOfWeek> = text.filter { it in '1'..'7' }.map { DayOfWeek.of(it.digitToInt()) }.toSet()

// Where a new event begins if nobody said more than the day: at the next full hour
fun nextHour(day: LocalDate, now: LocalDateTime): LocalDateTime = day.atTime(minOf(now.hour + 1, LAST_HOUR), 0)

private const val LAST_HOUR = 23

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

    fun remindAt(reminder: Reminder): LocalDateTime = (if (event.allDay) day.atTime(MorningTime) else start).minusMinutes(reminder.minutes ?: 0)

    // A new event like this one, only on this day
    fun alone(): Event = event.copy(
        id = 0, uid = "", start = start, end = end, saved = 0,
        repeat = Repeat.NEVER, until = null, skipped = emptySet(), every = 1, weekdays = emptySet(),
    )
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
// shown: the day that was edited, as it was. edited: how it is now. That day is always one of the new ones.
fun changeAll(event: Event, shown: Occurrence, edited: Event): Event {
    if (event.repeat == Repeat.NEVER || edited.repeat == Repeat.NEVER) return edited.tidy()
    val first = event.start.toLocalDate()
    val now = edited.start.toLocalDate()
    val shift = ChronoUnit.DAYS.between(shown.day, now)
    val isSame = edited.repeat == event.repeat

    // Where a day of an event goes that repeats by weeks. From Monday to Tuesday only the Mondays move, a week later all do.
    // If it was on Tuesdays before, too, the Mondays are not moved but gone.
    val isMoved = shown.day.dayOfWeek !in edited.days && now.dayOfWeek !in event.days
    fun moved(day: LocalDate) = if (shift % WEEK_DAYS == 0L || (isMoved && day.dayOfWeek == shown.day.dayOfWeek)) day.plusDays(shift) else day

    val begin = when {
        edited.repeat == Repeat.WEEK -> {
            val least = if (isSame) moved(first) else first.plusDays(shift)
            generateSequence(minOf(least, now)) { it.plusDays(1) }.first { it.dayOfWeek in edited.days && weeksBetween(now, it) % edited.every == 0L }
        }
        // It repeats in another way now: from the first such day on
        !isSame && edited.repeat == Repeat.MONTH -> generateSequence(YearMonth.from(minOf(first, now))) { it.plusMonths(1) }
            .filter { it.isValidDay(now.dayOfMonth) }.map { it.atDay(now.dayOfMonth) }.first { it >= minOf(first, now) }
        !isSame && edited.repeat == Repeat.YEAR -> generateSequence(YearMonth.of(minOf(first, now).year, now.month)) { it.plusYears(1) }
            .filter { it.isValidDay(now.dayOfMonth) }.map { it.atDay(now.dayOfMonth) }.first { it >= minOf(first, now) }
        shift == 0L -> first
        // From the 28th of February to the 27th: all others are on the 27th too, not a day earlier than before
        edited.repeat == Repeat.MONTH -> onDay(YearMonth.from(first).plusMonths(ChronoUnit.MONTHS.between(YearMonth.from(shown.day), YearMonth.from(now))), now.dayOfMonth)
        edited.repeat == Repeat.YEAR -> onDay(YearMonth.of(first.year + now.year - shown.day.year, now.month), now.dayOfMonth)
        else -> first.plusDays(shift)
    }
    val start = begin.atTime(edited.start.toLocalTime())
    val new = edited.copy(start = start, end = start.plus(Duration.between(edited.start, edited.end)))
    // The days that were left out move along. But not the short months that a file left out: on another day they are there.
    val skipped = when {
        !isSame -> emptySet()
        edited.repeat == Repeat.WEEK -> event.skipped.map(::moved).filter { new.numberOf(it) != null }.toSet()
        else -> {
            val short = if (new.start.dayOfMonth == event.start.dayOfMonth) emptySet() else event.leftOutMonths()
            (event.skipped - short).mapNotNull { event.numberOf(it) }.map { new.startOf(it).toLocalDate() }.toSet()
        }
    }
    // It may come to a day that was deleted before. The one that was edited must not disappear.
    return new.copy(skipped = skipped - now).tidy()
}

// Can all move along when this one goes to another day? Not if it goes to another day of the week on which the event is
// already, and not if some weeks are left out and it goes to one of those: the other days stay in their weeks.
fun canMoveAll(event: Event, shown: LocalDate, edited: Event): Boolean {
    val now = edited.start.toLocalDate()
    if (event.repeat != Repeat.WEEK || event.days.size == 1 || ChronoUnit.DAYS.between(shown, now) % WEEK_DAYS == 0L) return true
    return now.dayOfWeek !in event.days && weeksBetween(shown, now) % event.every == 0L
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

private fun Event.ringsFrom(reminder: Reminder, moment: Long, zone: ZoneId): Sequence<Ring> {
    // A day earlier: the clocks may have changed
    val day = Instant.ofEpochMilli(moment).atZone(zone).toLocalDate().minusDays(1)
    return occurrencesFrom(day).map { Ring(it, it.remindAt(reminder).millis(zone)) }
}

fun nextRing(events: List<Event>, after: Long, zone: ZoneId): Ring? =
    events.flatMap { event -> event.reminders.mapNotNull { one -> event.ringsFrom(one, after, zone).firstOrNull { it.at > after } } }.minByOrNull { it.at }

// What should have rung after "last" and up to now. One for each event: of one that repeats the newest, and with two reminders
// what comes next: if both were missed, "tomorrow" must not take the place of what is today.
fun dueRings(events: List<Event>, last: Long, now: Long, zone: ZoneId): List<Ring> = events.mapNotNull { event ->
    // If the clock was set back, "saved" lies in the future and says nothing
    val after = if (event.saved <= now) maxOf(last, event.saved) else last
    event.reminders.mapNotNull { one ->
        event.ringsFrom(one, after, zone).takeWhile { it.at <= now }
            .lastOrNull { it.at > after && now < maxOf(it.occurrence.over.millis(zone), it.at) + GRACE }
    }.minWithOrNull(compareBy<Ring> { it.occurrence.over.millis(zone) <= now }.thenBy { it.occurrence.start })
}.sortedBy { it.at }

// Those of an event that is typed now, whose time is over already: nobody is told any more. Not for what is over itself.
fun tooLate(event: Event, now: LocalDateTime): List<Reminder> {
    val one = Occurrence(event, event.start)
    return if (one.over <= now) emptyList() else event.reminders.filter { one.remindAt(it) <= now }
}

// "In 10 minutes" was pressed on the reminder of this day. at: when it comes again, in milliseconds.
data class Later(val event: Long, val day: LocalDate, val at: Long)

const val LATER = 10 * 60 * 1000L

fun textOf(later: List<Later>): String = later.joinToString(";") { "${it.event} ${it.day} ${it.at}" }

fun laterOf(text: String): List<Later> = text.split(';').mapNotNull { one ->
    val parts = one.split(' ')
    if (parts.size != 3) return@mapNotNull null
    try {
        Later(parts[0].toLong(), LocalDate.parse(parts[1]), parts[2].toLong())
    } catch (_: RuntimeException) {
        null
    }
}

// null: its event is gone or was moved, or it is long over
fun Later.ring(events: List<Event>, now: Long, zone: ZoneId): Occurrence? {
    val one = events.firstOrNull { it.id == event }?.occurrenceOn(day) ?: return null
    return one.takeIf { now < maxOf(it.over.millis(zone), at) + GRACE }
}

// Further away than it can be: the clock was set back. A minute more, as "now" can be from just before the button was pressed.
fun Later.isDue(now: Long) = at <= now || at > now + LATER + 60_000

// For the widget: what isn't over yet, from today on
fun upcoming(events: List<Event>, now: LocalDateTime, count: Int): List<Occurrence> {
    val today = now.toLocalDate()
    return events.flatMap { event -> event.occurrencesFrom(today).filter { it.over > now }.take(count).toList() }
        .sortedWith(compareBy<Occurrence> { maxOf(it.day, today) }.then(DayOrder)).take(count)
}

// When the widget has to be drawn again: something is over, or a new day begins
fun nextChange(shown: List<Occurrence>, now: LocalDateTime): LocalDateTime =
    (shown.map { it.over } + now.toLocalDate().plusDays(1).atStartOfDay()).filter { it > now }.min()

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

// Names that begin like this, or have a word that does. Of the same name only the newest one, those that begin so first.
fun suggestions(events: List<Event>, typed: String): List<Event> {
    val start = typed.trim()
    if (start.length < LEAST_TYPED) return emptyList()
    return events.filter { hasWord(it.name, start) }.sortedByDescending { it.start }.distinctBy { it.name.trim().lowercase() }
        .sortedByDescending { it.name.trim().startsWith(start, ignoreCase = true) }
}

private const val LEAST_TYPED = 2

private fun hasWord(text: String, start: String): Boolean {
    var at = text.indexOf(start, ignoreCase = true)
    while (at > 0 && text[at - 1].isLetterOrDigit()) at = text.indexOf(start, at + 1, ignoreCase = true)
    return at >= 0
}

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
