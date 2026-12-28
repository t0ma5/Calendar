// The days of a month, and the boxes to choose a day, a time or one of several things
package calendar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import calendar.app.R
import calendar.app.data.FirstDay
import calendar.app.data.LastDay
import calendar.app.data.Words
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

const val WEEK = 7

// Text so large that two things don't fit beside each other any more
@Composable
fun isLarge() = LocalDensity.current.fontScale > 1.3f

private const val ROWS = 6

fun weekStart(day: LocalDate, first: DayOfWeek): LocalDate = day.with(TemporalAdjusters.previousOrSame(first))

// Always six weeks, so nothing below it moves when the month changes
fun gridStart(month: YearMonth, first: DayOfWeek): LocalDate = weekStart(month.atDay(1), first)
fun gridEnd(month: YearMonth, first: DayOfWeek): LocalDate = gridStart(month, first).plusDays(WEEK * ROWS - 1L)

// "Mo Tu We". Not for screen readers: each day says its name.
@Composable
fun WeekdayRow(first: DayOfWeek) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics {}) {
        for (i in 0L until WEEK) Weekday(first.plus(i), Modifier.weight(1f))
    }
}

@Composable
fun Weekday(day: DayOfWeek, modifier: Modifier = Modifier) = Text(
    day.name.take(2).lowercase().replaceFirstChar { it.uppercase() }, modifier, MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center, softWrap = false, maxLines = 1, style = MaterialTheme.typography.labelSmall,
)

// colors: the squares below a day, three at most. count: how many events it has.
@Composable
fun DayGrid(
    month: YearMonth, first: DayOfWeek, chosen: LocalDate, words: Words,
    colors: (LocalDate) -> List<Color> = { emptyList() }, count: (LocalDate) -> Int? = { null }, onDay: (LocalDate) -> Unit,
) {
    val start = gridStart(month, first)
    Column(Modifier.fillMaxWidth()) {
        for (week in 0 until ROWS) {
            Row(Modifier.fillMaxWidth()) {
                for (i in 0 until WEEK) {
                    val day = start.plusDays(week * WEEK + i.toLong())
                    DayCell(day, YearMonth.from(day) == month, day == chosen, words, colors(day), count(day)) { onDay(day) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.DayCell(day: LocalDate, isInMonth: Boolean, isChosen: Boolean, words: Words, colors: List<Color>, count: Int?, onClick: () -> Unit) {
    val name = words.fullDay(day)
    val label = if (count == null) name else pluralStringResource(R.plurals.day_events, count, name, count)
    Column(
        Modifier
            .weight(1f)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                selected = isChosen
            }
            .heightIn(min = 48.dp)
            .today(day == words.today),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        DayNumber(day, isChosen, isInMonth)
        Row(Modifier.padding(top = 6.dp).heightIn(min = 5.dp), Arrangement.spacedBy(3.dp)) {
            for (color in colors) Box(Modifier.size(5.dp).background(color))
        }
    }
}

@Composable
fun Modifier.today(isToday: Boolean) = if (isToday) border(1.dp, MaterialTheme.colorScheme.onSurface) else this

// The chosen one has a line, so it isn't told by color alone
@Composable
fun DayNumber(day: LocalDate, isChosen: Boolean, isStrong: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val line = if (!isChosen) Modifier else Modifier.drawBehind { drawRect(scheme.onSurface, Offset(0f, size.height), Size(size.width, 2.dp.toPx())) }
    Text(
        "${day.dayOfMonth}", line.clearAndSetSemantics {}, if (isStrong || isChosen) scheme.onSurface else scheme.onSurfaceVariant,
        softWrap = false, maxLines = 1, style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun Buttons(actions: List<Action>) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp, Alignment.End), Arrangement.spacedBy(8.dp)) {
        actions.forEach { LineButton(it.text, it.onClick, strong = it.strong, danger = it.danger) }
    }
}

// The month is turned with the arrows, the year can be typed: a birthday is far back.
// extra: a button besides "Cancel", for example "For ever"
@Composable
fun DayBox(title: String, day: LocalDate, first: DayOfWeek, words: Words, onClose: () -> Unit, extra: Action? = null, onDay: (LocalDate) -> Unit) {
    val start = YearMonth.from(day.coerceIn(FirstDay, LastDay))
    var month by rememberSaveable { mutableStateOf(start) }
    var year by rememberSaveable { mutableStateOf("${start.year}") }
    fun turn(by: Long) {
        val to = month.plusMonths(by)
        if (to < YearMonth.from(FirstDay) || to > YearMonth.from(LastDay)) return
        month = to
        year = "${to.year}"
    }
    // While it is typed the month stays as it was
    val isWrong = year.toIntOrNull() != month.year
    val scheme = MaterialTheme.colorScheme
    Dialog(onClose) {
        // Less space at the sides than in other boxes: seven days need it
        Column(Modifier.widthIn(max = 344.dp).background(scheme.background).border(1.dp, scheme.outlineVariant).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(title, Modifier.padding(horizontal = 8.dp, vertical = 8.dp), scheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_previous, stringResource(R.string.month_before), { turn(-1) })
                val name = month.month.name.lowercase().replaceFirstChar { it.uppercase() }
                Text(
                    // "September" has no space there in large text
                    if (isLarge()) name.take(3) else name,
                    Modifier.weight(1f).semantics {
                        contentDescription = name
                        liveRegion = LiveRegionMode.Polite
                    },
                    scheme.onSurface, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                )
                IconAction(R.drawable.ic_next, stringResource(R.string.month_after), { turn(1) })
                PlainField(
                    year,
                    { text ->
                        year = text.filter { it in '0'..'9' }.take(4)
                        val typed = year.toIntOrNull()
                        if (typed != null && typed in FirstDay.year..LastDay.year) month = month.withYear(typed)
                    },
                    stringResource(R.string.year),
                    Modifier.width(with(LocalDensity.current) { 48.sp.toDp() } + 26.dp).border(1.dp, if (isWrong) scheme.error else scheme.outline).padding(12.dp),
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
            }
            if (isWrong) {
                Text(stringResource(R.string.wrong_year), Modifier.padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite }, scheme.error, style = MaterialTheme.typography.bodySmall)
            }
            WeekdayRow(first)
            DayGrid(month, first, day, words) { if (!isWrong) onDay(it) }
            Buttons(listOfNotNull(Action(stringResource(R.string.cancel), onClick = onClose), extra))
        }
    }
}

// What is there now stands in the empty fields, so only what is different has to be typed
@Composable
fun TimeBox(title: String, time: LocalTime, onClose: () -> Unit, onTime: (LocalTime) -> Unit) {
    var hour by rememberSaveable { mutableStateOf("") }
    var minute by rememberSaveable { mutableStateOf("") }
    var isWrong by rememberSaveable { mutableStateOf(false) }

    fun done() {
        val h = if (hour.isEmpty()) time.hour else hour.toInt()
        val m = if (minute.isEmpty()) time.minute else minute.toInt()
        isWrong = h > 23 || m > 59
        if (!isWrong) onTime(LocalTime.of(h, m))
    }

    Question(title, null, stringResource(R.string.choose), onClose, ::done) {
        val focus = LocalFocusManager.current
        val problem = if (isWrong) stringResource(R.string.wrong_time) else null
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LineField(
                hour,
                {
                    hour = digits(it)
                    isWrong = false
                    if (hour.length == 2) focus.moveFocus(FocusDirection.Next)
                },
                stringResource(R.string.hour), Modifier.weight(1f), "${time.hour}".padStart(2, '0'), problem,
                KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), showProblem = false,
            )
            LineField(
                minute,
                {
                    minute = digits(it)
                    isWrong = false
                },
                stringResource(R.string.minutes), Modifier.weight(1f), "${time.minute}".padStart(2, '0'), problem,
                KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), showProblem = false, onDone = ::done,
            )
        }
        if (problem != null) {
            Text(problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun digits(text: String) = text.filter { it in '0'..'9' }.take(2)

@Composable
fun <T> ChoiceBox(title: String, choices: List<Pair<T, String>>, chosen: T, onClose: () -> Unit, onChoose: (T) -> Unit) {
    ActionBox(title, null, onClose, listOf(Action(stringResource(R.string.cancel), onClick = onClose))) {
        Column {
            for ((choice, name) in choices) {
                Box(
                    Modifier.fillMaxWidth().selectable(choice == chosen, role = Role.RadioButton) { onChoose(choice) }.heightIn(min = 48.dp),
                    Alignment.CenterStart,
                ) {
                    Text(name + if (choice == chosen) "  •" else "", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

// Looks like a text field, but opens a box. label: null = said only to screen readers, with "spoken". note: good to know, but not wrong.
@Composable
fun ChooseField(value: String, spoken: String, modifier: Modifier = Modifier, label: String? = spoken, problem: String? = null, square: Color? = null, note: String? = null, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val all = stringResource(R.string.labelled, spoken, value)
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            Text(label, Modifier.clearAndSetSemantics {}, scheme.onSurfaceVariant, softWrap = false, maxLines = 1, style = MaterialTheme.typography.bodySmall)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .border(1.dp, if (problem != null) scheme.error else scheme.outline)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = all }
                .heightIn(min = 52.dp)
                .padding(14.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            if (square != null) Box(Modifier.size(12.dp).background(square))
            Text(value, Modifier.clearAndSetSemantics {}, scheme.onSurface, style = MaterialTheme.typography.bodyLarge)
        }
        if (note != null) {
            Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (problem != null) {
            Text(problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, scheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// The days of the week, any number of them. The last one can't be turned off.
@Composable
fun DaysField(chosen: List<DayOfWeek>, first: DayOfWeek, words: Words, modifier: Modifier = Modifier, onChange: (Set<DayOfWeek>) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.repeat_days), color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().border(1.dp, scheme.outline)) {
            for (i in 0L until WEEK) {
                val day = first.plus(i)
                val isOn = day in chosen
                Box(
                    Modifier
                        .weight(1f)
                        .toggleable(isOn, role = Role.Checkbox) { onChange(if (it) chosen.toSet() + day else chosen.toSet() - day) }
                        .semantics { contentDescription = words.name(day) }
                        .heightIn(min = 52.dp),
                    Alignment.Center,
                ) {
                    // A line too, so it isn't told by the two grays alone
                    val line = Modifier.drawBehind { if (isOn) drawRect(scheme.onSurface, Offset(0f, size.height + 4.dp.toPx()), Size(size.width, 2.dp.toPx())) }
                    Text(
                        words.name(day).take(2), line.clearAndSetSemantics {}, if (isOn) scheme.onSurface else scheme.onSurfaceVariant,
                        softWrap = false, maxLines = 1, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
