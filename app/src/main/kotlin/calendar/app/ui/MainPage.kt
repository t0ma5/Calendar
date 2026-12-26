// The first page: the month with the events of one day, or the week, and the search
package calendar.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import calendar.app.R
import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.FirstDay
import calendar.app.data.LastDay
import calendar.app.data.Occurrence
import calendar.app.data.Words
import calendar.app.data.daysOf
import calendar.app.data.excerpt
import calendar.app.data.marks
import calendar.app.data.nextRing
import calendar.app.data.partsOf
import calendar.app.data.search
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

// What the views need to draw events
class Shown(val events: List<Event>, private val calendars: List<EventCalendar>) {
    private val byId = calendars.associateBy { it.id }

    fun color(event: Event) = Color(byId[event.calendar]?.color ?: 0)

    // Said only when there is something to tell apart
    fun calendar(event: Event): String? = if (calendars.size > 1) byId[event.calendar]?.name else null
}

@Composable
fun MainPage(
    hands: Hands, words: Words, now: LocalDateTime, day: LocalDate, onDay: (LocalDate) -> Unit, isWeek: Boolean, onWeek: (Boolean) -> Unit, onOpen: (Page) -> Unit,
) {
    val app = hands.app
    val store = app.store
    // null: not searching
    var searched by rememberSaveable { mutableStateOf<String?>(null) }
    var isChoosing by rememberSaveable { mutableStateOf(false) }
    val calendars = store.calendars
    val shown = remember(store.events, calendars) { Shown(store.shown, calendars.orEmpty()) }
    val first = app.settings.firstDay
    fun open(one: Occurrence) = onOpen(Page(Kinds.EVENT, one.event.id, one.day))

    Column(Modifier.fillMaxSize().statusBarsPadding().besideCutout()) {
        val typed = searched
        if (typed != null) {
            BackHandler { searched = null }
            SearchRow(typed, { searched = it }, stringResource(R.string.search), stringResource(R.string.close_search)) { searched = null }
            Results(shown, typed, words, ::open)
            return@Column
        }
        TopRow {
            Box(Modifier.weight(1f)) {
                Box(
                    Modifier.clickable(onClickLabel = stringResource(R.string.choose_date), role = Role.Button) { isChoosing = true }.heightIn(min = 48.dp)
                        .padding(start = SidePadding, end = 12.dp),
                    Alignment.CenterStart,
                ) {
                    Caps(words.month(YearMonth.from(day), isShort = isLarge()), Modifier.semantics { heading() }, MaterialTheme.typography.labelLarge)
                }
            }
            if (calendars != null) {
                IconAction(R.drawable.ic_search, stringResource(R.string.search), { searched = "" })
                IconAction(R.drawable.ic_add, stringResource(R.string.new_event), { onOpen(Page(Kinds.EVENT, day = day)) })
            }
            MenuAction(R.drawable.ic_more, stringResource(R.string.menu)) {
                listOf(
                    Choice(R.string.today) { onDay(words.today) },
                    Choice(R.string.calendars) { onOpen(Page(Kinds.CALENDARS)) },
                    Choice(R.string.settings) { onOpen(Page(Kinds.SETTINGS)) },
                )
            }
        }
        if (app.settings.backupFailed) {
            Notice(stringResource(R.string.backup_failed), Action(stringResource(R.string.settings)) { onOpen(Page(Kinds.SETTINGS)) })
        }
        // After a restore on a new phone nobody has said yes to them. Not for what is over.
        val hasNext = remember(store.events, words.today) { nextRing(store.events, System.currentTimeMillis(), ZoneId.systemDefault()) != null }
        if (hasNext) RemindersOff(hands)
        when {
            calendars != null -> {
                Tabs(listOf(false to stringResource(R.string.month), true to stringResource(R.string.week)), isWeek, onWeek)
                if (isWeek) {
                    WeekView(shown, first, day, onDay, now, words, ::open, { on, time -> onOpen(Page(Kinds.EVENT, day = on, time = time)) }) {
                        onDay(it)
                        onWeek(false)
                    }
                } else {
                    MonthView(shown, first, day, onDay, words, ::open)
                }
            }
            store.hasFailed -> FailedPage(stringResource(R.string.cant_read), Action(stringResource(R.string.again)) { app.scope.launch { store.ready() } })
        }
    }
    if (isChoosing) {
        DayBox(stringResource(R.string.choose_date), day, first, words, { isChoosing = false }) {
            onDay(it)
            isChoosing = false
        }
    }
}

// Turns to the page when it is changed from outside, and tells when the user has turned it.
// Not kept by itself: the day decides on which page it begins.
@Composable
fun rememberTurning(page: Int, count: Int, onPage: (Int) -> Unit): PagerState {
    val state = remember { PagerState(currentPage = page) { count } }
    val current by rememberUpdatedState(page)
    val turned by rememberUpdatedState(onPage)
    LaunchedEffect(page) { if (state.currentPage != page) state.scrollToPage(page) }
    LaunchedEffect(state) { snapshotFlow { state.settledPage }.collect { if (it != current) turned(it) } }
    return state
}

private val FirstMonth = YearMonth.from(FirstDay)
private val Months = ChronoUnit.MONTHS.between(FirstMonth, YearMonth.from(LastDay)).toInt() + 1

@Composable
private fun MonthView(shown: Shown, first: DayOfWeek, day: LocalDate, onDay: (LocalDate) -> Unit, words: Words, onOpen: (Occurrence) -> Unit) {
    val pager = rememberTurning(ChronoUnit.MONTHS.between(FirstMonth, YearMonth.from(day)).toInt(), Months) {
        val month = FirstMonth.plusMonths(it.toLong())
        onDay(if (month == YearMonth.from(words.today)) words.today else month.atDay(1))
    }
    val grid = @Composable {
        WeekdayRow(first)
        HorizontalPager(pager, verticalAlignment = Alignment.Top) { page ->
            val month = FirstMonth.plusMonths(page.toLong())
            val days = remember(shown, month, first) { daysOf(shown.events, gridStart(month, first), gridEnd(month, first)) }
            DayGrid(
                month, first, day, words,
                { on -> days[on].orEmpty().map { shown.color(it.event) }.distinct().take(3) },
                { on -> days[on].orEmpty().size }, onDay,
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            // Held sideways there is no space below the month
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) { grid() }
                DayList(shown, day, words, onOpen, Modifier.weight(1f))
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.page().padding(horizontal = 8.dp)) { grid() }
                HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                DayList(shown, day, words, onOpen, Modifier.page().weight(1f))
            }
        }
    }
}

@Composable
private fun DayList(shown: Shown, day: LocalDate, words: Words, onOpen: (Occurrence) -> Unit, modifier: Modifier) {
    val list = remember(shown, day) { daysOf(shown.events, day, day)[day].orEmpty() }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
        item {
            Text(
                words.day(day), Modifier.padding(horizontal = SidePadding).padding(top = 14.dp, bottom = 10.dp).semantics { heading() },
                MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (list.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Caps(stringResource(R.string.no_events), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        items(list) { one ->
            val note = listOf(words.hours(one, day), one.event.place).filter { it.isNotEmpty() }.joinToString(" · ")
            EventRow(shown, one, AnnotatedString(words.name(one.event)), AnnotatedString(note)) { onOpen(one) }
        }
    }
}

// A line, the square of its calendar, the name, and below it when and where
@Composable
private fun EventRow(shown: Shown, one: Occurrence, name: AnnotatedString, note: AnnotatedString, excerpt: AnnotatedString? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The color alone tells nothing to some
    val calendar = shown.calendar(one.event)?.take(SHORT)
    Column(Modifier.clickable(onClick = onClick).fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = SidePadding, vertical = 14.dp), Arrangement.spacedBy(14.dp)) {
            Box(Modifier.padding(top = 7.dp).size(10.dp).background(shown.color(one.event)))
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(name, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(note, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (excerpt != null) Text(excerpt, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (calendar != null && isLarge()) Caps(calendar, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            if (calendar != null && !isLarge()) Caps(calendar, Modifier.padding(top = 4.dp), MaterialTheme.typography.labelSmall, colors.onSurfaceVariant)
        }
    }
}

private const val SHORT = 14

// What was found is bright and heavier, the words around it are quiet. Without a find the text stays as it is.
@Composable
private fun marked(text: String, parts: List<String>): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    val places = marks(text, parts)
    if (places.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        addStyle(SpanStyle(color = colors.onSurfaceVariant), 0, text.length)
        for (place in places) addStyle(SpanStyle(color = colors.onSurface, fontWeight = FontWeight.Medium), place.first, place.last + 1)
    }
}

@Composable
private fun Results(shown: Shown, typed: String, words: Words, onOpen: (Occurrence) -> Unit) {
    val found = remember(shown, typed, words.today) { search(shown.events, typed, words.today) }
    val parts = remember(typed) { partsOf(typed) }
    if (found.isEmpty()) {
        if (typed.isNotBlank()) Empty(stringResource(R.string.nothing_found))
        return
    }
    Box(Modifier.fillMaxSize().imePadding(), Alignment.TopCenter) {
        LazyColumn(Modifier.page(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            items(found, { it.event.id }) { one ->
                val event = one.event
                // "No name" and the time were not searched, so nothing is marked there
                val name = if (event.name.isEmpty()) AnnotatedString(words.name(event)) else marked(event.name, parts)
                val place = marked(event.place, parts)
                val note = buildAnnotatedString {
                    append(words.moment(one))
                    if (place.isNotEmpty()) {
                        append(" · ")
                        append(place)
                    }
                }
                EventRow(shown, one, name, note, excerpt(event, parts)?.let { marked(it, parts) }) { onOpen(one) }
            }
        }
    }
}
