// An event that another app wants to add: "Add to calendar". It only fills in the page, saving is up to the user.
package calendar.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

// isOnce: it should repeat in a way this app doesn't know
class Given(val event: Event, val isOnce: Boolean)

// begin, end: in milliseconds, null = the app didn't say. rule: how it repeats, as in an .ics file. here: the time zone of this phone.
fun given(name: String, place: String, note: String, begin: Long?, end: Long?, allDay: Boolean, rule: String, now: LocalDateTime, here: ZoneId): Given {
    fun time(at: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), here)

    // Android wants days as midnight in UTC, but some apps give midnight on this phone
    fun midnight(at: Long): LocalDate? =
        listOf(LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneOffset.UTC), time(at)).firstOrNull { it.toLocalTime() == LocalTime.MIDNIGHT }?.toLocalDate()

    fun isKnown(day: LocalDate) = day in FirstDay..LastDay

    val first: LocalDateTime
    val last: LocalDateTime
    if (allDay) {
        val from = begin?.let { midnight(it) ?: time(it).toLocalDate() }?.takeIf(::isKnown) ?: now.toLocalDate()
        // Midnight is the first moment after it
        val to = end?.let { midnight(it)?.minusDays(1) ?: time(it).toLocalDate() }?.takeIf { isKnown(it) && it >= from } ?: from
        first = from.atStartOfDay()
        last = to.atStartOfDay()
    } else {
        first = begin?.let { time(it).truncatedTo(ChronoUnit.MINUTES) }?.takeIf { isKnown(it.toLocalDate()) } ?: nextHour(now.toLocalDate(), now)
        last = end?.let { time(it).truncatedTo(ChronoUnit.MINUTES) }?.takeIf { isKnown(it.toLocalDate()) && it >= first } ?: first.plusHours(1)
    }
    val event = Event(name = oneLine(name), place = oneLine(place), note = note.trim().take(MOST_GIVEN), start = first, end = last, allDay = allDay)
    if (rule.isBlank()) return Given(event, false)
    val repeating = withRule(event, rule, here)
    return Given(repeating ?: event, repeating == null)
}

// Android keeps what is typed when it stops the app, but not much, and other apps can open several such pages
private const val MOST_GIVEN = 10_000

private fun oneLine(text: String) = text.replace('\n', ' ').replace('\r', ' ').trim().take(MOST_NAME)
