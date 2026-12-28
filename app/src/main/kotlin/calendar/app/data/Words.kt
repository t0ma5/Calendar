// Days and times as people say them. The app is in English only, so the names of days and months are too.
package calendar.app.data

import android.content.res.Resources
import calendar.app.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun form(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)

private val Time = form("HH:mm")
private val ThisYear = form("EEEE, d MMMM")
private val OtherYear = form("d MMMM uuuu")
private val Short = form("d MMM uuuu")
private val Month = form("MMMM uuuu")
private val ShortMonth = form("MMM uuuu")

data class Words(private val resources: Resources, val today: LocalDate) {
    fun time(time: LocalTime): String = time.format(Time)

    fun time(time: LocalDateTime) = time(time.toLocalTime())

    // "Today", "Friday, 21 November", in other years "21 November 2025"
    fun day(day: LocalDate): String = when (day) {
        today -> resources.getString(R.string.today)
        today.minusDays(1) -> resources.getString(R.string.yesterday)
        today.plusDays(1) -> resources.getString(R.string.tomorrow)
        else -> fullDay(day)
    }

    fun fullDay(day: LocalDate): String = day.format(if (day.year == today.year) ThisYear else OtherYear)

    fun shortDay(day: LocalDate): String = day.format(Short)

    fun month(month: YearMonth, isShort: Boolean = false): String = month.format(if (isShort) ShortMonth else Month)

    // "21 Nov 2025 · 14:05"
    fun dayAndTime(time: LocalDateTime) = shortDay(time.toLocalDate()) + " · " + time(time)

    fun name(event: Event) = event.name.ifEmpty { resources.getString(R.string.no_name) }

    // In the list of one day: "14:00 – 15:00", or what of a longer event is on this day
    fun hours(one: Occurrence, day: LocalDate): String {
        val begins = one.day == day
        val ends = one.lastDay == day
        return when {
            one.event.allDay || (!begins && !ends) -> resources.getString(R.string.all_day)
            begins && ends -> span(one)
            begins -> resources.getString(R.string.from_time, time(one.start))
            else -> resources.getString(R.string.until_time, time(one.end))
        }
    }

    private fun span(one: Occurrence) = if (one.start == one.end) time(one.start) else resources.getString(R.string.span, time(one.start), time(one.end))

    // Events of a whole day remind at a fixed time, so it is said
    fun reminder(reminder: Reminder, allDay: Boolean): String = when (reminder) {
        Reminder.NEVER -> resources.getString(R.string.reminder_never)
        Reminder.START -> if (allDay) resources.getString(R.string.reminder_that_day, time(MorningTime)) else resources.getString(R.string.reminder_start)
        Reminder.TEN_MINUTES -> resources.getString(R.string.reminder_ten)
        Reminder.HALF_HOUR -> resources.getString(R.string.reminder_half_hour)
        Reminder.HOUR -> resources.getString(R.string.reminder_hour)
        Reminder.DAY -> if (allDay) resources.getString(R.string.reminder_day_before, time(MorningTime)) else resources.getString(R.string.reminder_day)
    }

    // One in each line
    fun reminders(event: Event): String = event.reminders.joinToString("\n") { reminder(it, event.allDay) }

    // "Mon, Thu"
    fun days(days: Collection<DayOfWeek>): String = days.sorted().joinToString(", ") { name(it).take(3) }

    fun name(day: DayOfWeek): String = day.name.lowercase().replaceFirstChar { it.uppercase() }

    // Everything about it: "Every 2 weeks · Mon, Thu"
    fun repeat(event: Event): String = repeat(event.repeat, event.every) + if (event.days.size > 1) " · " + days(event.days) else ""

    fun repeat(repeat: Repeat, every: Int): String = if (repeat == Repeat.WEEK && every > 1) resources.getString(R.string.repeat_weeks, every) else resources.getString(
        when (repeat) {
            Repeat.NEVER -> R.string.repeat_never
            Repeat.DAY -> R.string.repeat_day
            Repeat.WEEK -> R.string.repeat_week
            Repeat.MONTH -> R.string.repeat_month
            Repeat.YEAR -> R.string.repeat_year
        },
    )

    // "Today · 14:00 – 15:00", for notifications and the search
    fun moment(one: Occurrence): String = when {
        one.day != one.lastDay && one.event.allDay -> resources.getString(R.string.span, shortDay(one.day), shortDay(one.lastDay))
        one.day != one.lastDay -> resources.getString(R.string.span, dayAndTime(one.start), dayAndTime(one.end))
        one.event.allDay -> day(one.day) + " · " + resources.getString(R.string.all_day)
        else -> day(one.day) + " · " + span(one)
    }
}
