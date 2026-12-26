// Seven days beside each other, with their hours
package calendar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import calendar.app.R
import calendar.app.data.DAY_MINUTES
import calendar.app.data.FirstDay
import calendar.app.data.LastDay
import calendar.app.data.Occurrence
import calendar.app.data.Words
import calendar.app.data.daysOf
import calendar.app.data.place
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

private const val HOURS = 24

// So the first look isn't at the night
private const val MORNING = 7
private val HourHeight = 52.dp

// Above the hours there is space for that many, then "+2"
private const val LONG = 3

// onNew: an empty hour was pressed. onMore: there are more events on this day than fit.
@Composable
fun WeekView(
    shown: Shown, first: DayOfWeek, day: LocalDate, onDay: (LocalDate) -> Unit, now: LocalDateTime, words: Words,
    onOpen: (Occurrence) -> Unit, onNew: (LocalDate, LocalTime) -> Unit, onMore: (LocalDate) -> Unit,
) {
    val density = LocalDensity.current
    // All weeks are scrolled to the same hour
    val scroll = rememberScrollState(with(density) { (HourHeight * MORNING).roundToPx() })
    // Wide enough for "23", also with large text
    val side = with(density) { 20.sp.toDp() } + 12.dp
    // Another first day means other weeks
    key(first) {
        val begin = weekStart(FirstDay, first)
        val count = (ChronoUnit.DAYS.between(begin, LastDay) / WEEK).toInt() + 1
        val pager = rememberTurning((ChronoUnit.DAYS.between(begin, day) / WEEK).toInt(), count) {
            val start = begin.plusWeeks(it.toLong())
            val isThisWeek = words.today >= start && words.today < start.plusWeeks(1)
            onDay(if (isThisWeek) words.today else start.plusDays(ChronoUnit.DAYS.between(weekStart(day, first), day)))
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = Alignment.Top) { page ->
            val start = begin.plusWeeks(page.toLong())
            val days = remember(shown, start) { daysOf(shown.events, start, start.plusDays(WEEK - 1L)) }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(side))
                    for (i in 0L until WEEK) DayHead(start.plusDays(i), day, words, days[start.plusDays(i)].orEmpty().size, onDay)
                }
                if (days.values.any { all -> all.any { it.isLong } }) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Spacer(Modifier.width(side))
                        for (i in 0L until WEEK) LongEvents(shown, start.plusDays(i), days[start.plusDays(i)].orEmpty().filter { it.isLong }, words, onOpen, onMore)
                    }
                }
                HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).navigationBarsPadding()) {
                    Hours(side)
                    for (i in 0L until WEEK) DayColumn(shown, start.plusDays(i), days[start.plusDays(i)].orEmpty(), now, words, onOpen, onNew)
                }
            }
        }
    }
}

@Composable
private fun RowScope.DayHead(day: LocalDate, chosen: LocalDate, words: Words, count: Int, onDay: (LocalDate) -> Unit) {
    val name = words.fullDay(day)
    val label = pluralStringResource(R.plurals.day_events, count, name, count)
    Column(
        Modifier
            .weight(1f)
            .clickable(role = Role.Button) { onDay(day) }
            .semantics {
                contentDescription = label
                selected = day == chosen
            }
            .heightIn(min = 48.dp)
            .today(day == words.today)
            .padding(vertical = 4.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Weekday(day.dayOfWeek, Modifier.clearAndSetSemantics {})
        DayNumber(day, day == chosen)
    }
}

@Composable
private fun RowScope.LongEvents(shown: Shown, day: LocalDate, events: List<Occurrence>, words: Words, onOpen: (Occurrence) -> Unit, onMore: (LocalDate) -> Unit) {
    Column(Modifier.weight(1f)) {
        val some = if (events.size > LONG) events.take(LONG - 1) else events
        for (one in some) EventBlock(shown, one, day, words, Modifier.fillMaxWidth().heightIn(min = 28.dp), 1) { onOpen(one) }
        val more = events.size - some.size
        if (more > 0) {
            val label = pluralStringResource(R.plurals.more_events_spoken, more, more)
            Box(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onMore(day) }.semantics { contentDescription = label }.heightIn(min = 28.dp),
                Alignment.Center,
            ) {
                Text(stringResource(R.string.more_events, more), Modifier.clearAndSetSemantics {}, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun Hours(side: Dp) {
    Column(Modifier.width(side).clearAndSetSemantics {}) {
        for (hour in 0 until HOURS) {
            Text(
                "$hour", Modifier.height(HourHeight).fillMaxWidth().padding(end = 6.dp, top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End, softWrap = false, maxLines = 1, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
            )
        }
    }
}

@Composable
private fun RowScope.DayColumn(
    shown: Shown, day: LocalDate, events: List<Occurrence>, now: LocalDateTime, words: Words, onOpen: (Occurrence) -> Unit, onNew: (LocalDate, LocalTime) -> Unit,
) {
    val lines = MaterialTheme.colorScheme.outlineVariant
    val strong = MaterialTheme.colorScheme.onSurface
    val placed = remember(events, day) { place(events, day) }
    val new by rememberUpdatedState(onNew)
    BoxWithConstraints(
        Modifier
            .weight(1f)
            .height(HourHeight * HOURS)
            .drawBehind {
                val thin = 1.dp.toPx()
                drawLine(lines, Offset(0f, 0f), Offset(0f, size.height), thin)
                for (hour in 1 until HOURS) {
                    val y = size.height * hour / HOURS
                    drawLine(lines, Offset(0f, y), Offset(size.width, y), thin)
                }
            }
            .pointerInput(day) { detectTapGestures { new(day, LocalTime.of((it.y / size.height * HOURS).toInt().coerceIn(0, HOURS - 1), 0)) } },
    ) {
        fun at(minutes: Int): Dp = HourHeight * HOURS * (minutes.toFloat() / DAY_MINUTES)
        for (one in placed) {
            val width = maxWidth / one.columns
            EventBlock(
                shown, one.one, day, words,
                Modifier.offset(width * one.column, at(one.from)).size(width, at(one.to - one.from)), Int.MAX_VALUE,
            ) { onOpen(one.one) }
        }
        if (now.toLocalDate() == day) {
            Box(Modifier.offset(y = at(now.hour * 60 + now.minute)).fillMaxWidth().height(2.dp).background(strong))
        }
    }
}

// A thin border, the square of its calendar and as much of the name as fits
@Composable
private fun EventBlock(shown: Shown, one: Occurrence, day: LocalDate, words: Words, modifier: Modifier, lines: Int, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val label = listOfNotNull(words.name(one.event), words.hours(one, day), shown.calendar(one.event)).joinToString(", ")
    val square = @Composable { Box(Modifier.size(6.dp).background(shown.color(one.event).takeIf { it != Color.Transparent } ?: scheme.outline)) }
    val name = @Composable {
        Text(
            words.name(one.event), Modifier.clearAndSetSemantics {}, scheme.onSurface, softWrap = lines > 1, maxLines = lines, overflow = TextOverflow.Clip,
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp, lineHeight = 14.sp),
        )
    }
    Box(
        modifier
            .padding(1.dp)
            .background(scheme.background)
            .border(1.dp, scheme.outline)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .clipToBounds()
            .padding(horizontal = 2.dp, vertical = 3.dp),
    ) {
        // Among the hours the name needs the whole width: events beside each other are narrow
        if (lines == 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                square()
                name()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                square()
                name()
            }
        }
    }
}
