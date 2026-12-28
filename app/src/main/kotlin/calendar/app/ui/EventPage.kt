// A new event, or changing one
package calendar.app.ui

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import calendar.app.R
import calendar.app.data.Event
import calendar.app.data.MOST_NAME
import calendar.app.data.MOST_NOTE
import calendar.app.data.Occurrence
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import calendar.app.data.Settings
import calendar.app.data.Store
import calendar.app.data.Words
import calendar.app.data.canMoveAll
import calendar.app.data.changeAll
import calendar.app.data.nextHour
import calendar.app.data.suggestions
import calendar.app.data.textOf
import calendar.app.data.tooLate
import calendar.app.data.weekdaysOf
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Texts are what Android can keep when it stops the app. The days that are left out are read again.
private fun pack(event: Event) = listOf(
    event.id.toString(), event.uid, event.calendar.toString(), event.name, event.place, event.note, event.start.toString(), event.end.toString(),
    event.allDay.toString(), event.repeat.name, event.until?.toString().orEmpty(), event.reminder.name,
    event.every.toString(), textOf(event.weekdays), event.second.name,
)

private fun unpack(texts: List<String>) = Event(
    texts[0].toLong(), texts[1], texts[2].toLong(), texts[3], texts[4], texts[5], LocalDateTime.parse(texts[6]), LocalDateTime.parse(texts[7]),
    texts[8].toBoolean(), Repeat.valueOf(texts[9]), texts[10].ifEmpty { null }?.let { LocalDate.parse(it) }, reminder = Reminder.valueOf(texts[11]),
    every = texts[12].toInt(), weekdays = weekdaysOf(texts[13]), second = Reminder.valueOf(texts[14]),
)

// Nothing is kept for an empty list
private val EventSaver = listSaver<Event?, String>({ event -> event?.let(::pack).orEmpty() }, { texts -> unpack(texts) })

// What was there before is read again from the database, so a long note isn't kept twice. Only a new event isn't in there.
private fun beforeSaver(isCopy: Boolean) = listSaver<Event?, String>(
    { event -> if (event == null || event.id != 0L || isCopy) emptyList() else pack(event) },
    { texts -> unpack(texts) },
)

private const val MOST_SUGGESTIONS = 3

private enum class Ask { START_DAY, START_TIME, END_DAY, END_TIME, REPEAT, UNTIL, REMINDER, SECOND, CALENDAR, LEAVE, SAVE_WHICH, STOP }

// An hour long, on the chosen day at the next full hour. given: from another app.
private fun newEvent(page: Page, given: Event?, store: Store, settings: Settings): Event {
    val now = LocalDateTime.now()
    val day = page.day ?: now.toLocalDate()
    val start = page.time?.let { day.atTime(it) } ?: nextHour(day, now)
    val calendars = store.calendars.orEmpty()
    val calendar = calendars.firstOrNull { it.id == settings.lastCalendar && it.isShown } ?: calendars.firstOrNull { it.isShown } ?: calendars.first()
    if (given != null) return given.copy(calendar = calendar.id, reminder = settings.usualReminder(given.allDay))
    return Event(calendar = calendar.id, start = start, end = start.plusHours(1), reminder = settings.reminder)
}

// onSaved: the event and the day where it is now
@Composable
fun EventPage(hands: Hands, words: Words, now: LocalDateTime, page: Page, given: Event?, onClose: () -> Unit, onSaved: (Long, LocalDate) -> Unit) {
    val app = hands.app
    val store = app.store
    // As it was when the page was opened, and as it is typed now
    var before by rememberSaveable(stateSaver = remember { beforeSaver(page.from != 0L) }) { mutableStateOf<Event?>(null) }
    var typed by rememberSaveable(stateSaver = EventSaver) { mutableStateOf<Event?>(null) }
    // An old notification can ask for a day that isn't there any more, so this may be another one than that of the page
    var opened by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    // The day that was chosen for the start. Choosing days of the week can move the start, but not this.
    var picked by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    // The place that a name from before has filled in: with another name it may go again. A calendar that was chosen stays.
    var filledPlace by rememberSaveable { mutableStateOf("") }
    var isCalendarChosen by rememberSaveable { mutableStateOf(false) }
    var ask by rememberSaveable { mutableStateOf<Ask?>(null) }
    // Saving was tried: what is wrong is shown now
    var isChecked by rememberSaveable { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    val isNew = page.id == 0L

    LaunchedEffect(Unit) {
        val isReady = store.ready()
        if (page.id != 0L) app.reminders.hide(page.id)
        // Android stopped the app, or another page was on top
        val isBack = typed != null
        if (isBack && before != null) return@LaunchedEffect
        val start = when {
            !isReady -> null
            page.from != 0L -> occurrence(page.copy(id = page.from), store, words.today)?.alone()
            isNew -> newEvent(page, given, store, app.settings)
            else -> occurrence(opened?.let { page.copy(day = it) } ?: page, store, words.today)?.let { it.event.copy(start = it.start, end = it.end) }
        }
        // Moved meanwhile on a page above this one: what was typed belongs to a day that isn't there any more
        val isMoved = isBack && start != null && start.repeat != Repeat.NEVER && start.start.toLocalDate() != opened
        if (start == null || isMoved) {
            hands.messages.show(app.getString(if (isReady) R.string.event_gone else R.string.cant_read))
            onClose()
            return@LaunchedEffect
        }
        before = start
        opened = start.start.toLocalDate()
        if (!isBack) {
            typed = start
            picked = opened
            // A copy on the same day makes no sense
            if (page.from != 0L) ask = Ask.START_DAY
        }
    }

    val event = typed
    val old = before
    // The day that was opened, as it was. The event itself may begin long before it.
    val whole = store.event(page.id)
    val isChanged = event != null && old != null && event.copy(skipped = emptySet(), saved = 0) != old.copy(skipped = emptySet(), saved = 0)

    // Of an event that is there already an old reminder has simply rung
    val late = if (event != null && (isNew || event.start != old?.start || event.reminders != old?.reminders)) tooLate(event, now) else emptyList()

    fun close() {
        if (isSaving) return
        if (isChanged) ask = Ask.LEAVE else onClose()
    }

    // In the scope of the app: it is saved also if the app is left now
    fun write(day: LocalDate, work: suspend () -> Long) {
        ask = null
        isSaving = true
        app.scope.launch {
            try {
                val id = work()
                if (page.id != 0L) app.reminders.forget(page.id)
                // The note below the reminder may never have been on the screen
                val isOther = isNew || event?.start != old?.start || event?.reminders != old?.reminders
                val late = if (event == null || !isOther) emptyList() else tooLate(event, LocalDateTime.now())
                if (late.isNotEmpty() && late == event?.reminders) hands.messages.show(app.getString(if (event.repeat == Repeat.NEVER) R.string.saved_too_late else R.string.saved_too_late_once))
                onSaved(id, day)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The page stays with everything that was typed
                Log.w("Calendar", "Not saved", e)
                hands.messages.show(app.getString(R.string.not_saved))
            } finally {
                isSaving = false
            }
        }
    }

    fun ready(now: Event) = now.copy(name = now.name.trim(), place = now.place.trim(), note = now.note.trim(), saved = System.currentTimeMillis())

    fun saveAll(now: Event) = write(now.start.toLocalDate()) {
        val shownBefore = old?.let { Occurrence(it, it.start) }
        val id = store.put(if (whole == null || shownBefore == null) ready(now).tidy() else changeAll(whole, shownBefore, ready(now)))
        if (isNew) app.settings.lastCalendar = now.calendar
        id
    }

    fun saveOne(now: Event, all: Event, day: LocalDate) = write(now.start.toLocalDate()) {
        store.split(all, day, ready(now))
    }

    // An event from a file can be without a name
    val nameProblem = if (event != null && event.name.isBlank() && (isNew || old?.name?.isNotBlank() == true)) stringResource(R.string.type_name) else null
    val endProblem = if (event != null && event.end < event.start) stringResource(R.string.ends_too_early) else null
    val repeatProblem = if (event != null && endProblem == null && !event.canRepeat) stringResource(R.string.repeat_too_long) else null
    val untilProblem = if (event?.until != null && event.repeat != Repeat.NEVER && event.until < event.start.toLocalDate()) stringResource(R.string.last_day_too_early) else null

    fun save() {
        if (event == null || old == null || isSaving) return
        isChecked = true
        if (listOf(nameProblem, endProblem, repeatProblem, untilProblem).any { it != null }) return
        when {
            !isNew && !isChanged -> onClose()
            whole == null || whole.repeat == Repeat.NEVER -> saveAll(event)
            event.repeat == Repeat.NEVER -> ask = Ask.STOP
            // How it repeats can only be changed for all of them. On another day of the week it can be only this one.
            event.repeat != whole.repeat || event.every != whole.every || event.until != whole.until || event.days != old.startingAt(event.start).days -> saveAll(event)
            else -> ask = Ask.SAVE_WHICH
        }
    }

    // A new event gets the usual reminder of the other kind, unless somebody chose one
    fun turnAllDay(now: Event, isOn: Boolean) {
        val usual = app.settings.usualReminder(now.allDay)
        val isUsual = isNew && page.from == 0L && now.reminder == usual && now.second == Reminder.NEVER
        typed = now.withAllDay(isOn).let { if (isUsual) it.copy(reminder = app.settings.usualReminder(isOn)) else it }
    }

    // Only for an event that is typed here: another app and a copy bring their own place
    val canSuggest = isNew && page.from == 0L && page.given == 0L
    val alike = remember(store.events, store.calendars, canSuggest, event?.name) { if (canSuggest && event != null) suggestions(store.shown, event.name) else emptyList() }

    fun isPlaceTyped(now: Event) = now.place.isNotBlank() && now.place != filledPlace

    fun take(now: Event, like: Event) = now.named(like, isPlaceTyped(now), isCalendarChosen)

    // Without what was there before nothing can be saved: a series would lose its first days
    val canSave = !isSaving && old != null
    ToolScreen(stringResource(if (isNew) R.string.new_event else R.string.edit_event), ::close, {
        if (event != null) IconAction(R.drawable.ic_check, stringResource(R.string.save), ::save, enabled = canSave)
    }) {
        if (event != null) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                // What would change nothing is left out
                val suggested = alike.filter { take(event, it) != event }.take(MOST_SUGGESTIONS)
                Form(hands, words, late, event, suggested, {
                    typed = take(event, it)
                    if (!isPlaceTyped(event)) filledPlace = it.place
                }, { typed = it }, { turnAllDay(event, it) }, { typed = event.onDays(it, picked ?: event.start.toLocalDate()) }, { ask = it }, nameProblem.takeIf { isChecked }, endProblem, repeatProblem, untilProblem)
            }
        }
    }
    if (event == null || old == null) return

    fun change(now: Event) {
        typed = now
        ask = null
    }

    // The end goes along, so the event stays as long as it is. As long as nobody chose other days of the week, they are
    // counted from those before: from Monday over Thursday to Friday is the same as from Monday to Friday.
    fun startAt(start: LocalDateTime) {
        if (start.toLocalDate() != event.start.toLocalDate()) picked = start.toLocalDate()
        val isAsBefore = event.repeat == old.repeat && event.days == old.startingAt(event.start).days
        change(event.startingAt(start).copy(weekdays = (if (isAsBefore) old else event).startingAt(start).weekdays))
    }

    val first = app.settings.firstDay
    val cancel = Action(stringResource(R.string.cancel)) { ask = null }
    when (ask) {
        null -> Unit
        Ask.START_DAY -> DayBox(stringResource(R.string.starts), event.start.toLocalDate(), first, words, { ask = null }) { startAt(it.atTime(event.start.toLocalTime())) }
        Ask.START_TIME -> TimeBox(stringResource(R.string.start_time), event.start.toLocalTime(), { ask = null }) { startAt(event.start.toLocalDate().atTime(it)) }
        Ask.END_DAY -> DayBox(stringResource(R.string.ends), event.end.toLocalDate(), first, words, { ask = null }) { change(event.copy(end = it.atTime(event.end.toLocalTime()))) }
        Ask.END_TIME -> TimeBox(stringResource(R.string.end_time), event.end.toLocalTime(), { ask = null }) { change(event.copy(end = event.end.toLocalDate().atTime(it))) }
        Ask.REPEAT -> {
            // More weeks than two can only come from a file
            val choices = Repeat.entries.flatMap { repeat -> (if (repeat == Repeat.WEEK) setOf(1, 2, event.every).sorted() else listOf(1)).map { repeat to it } }
            ChoiceBox(stringResource(R.string.repeat), choices.map { it to words.repeat(it.first, it.second) }, event.repeat to event.every, { ask = null }) { (repeat, every) ->
                change(
                    event.copy(
                        repeat = repeat, every = every, until = event.until.takeIf { repeat != Repeat.NEVER },
                        weekdays = if (repeat == Repeat.WEEK) event.weekdays else emptySet(),
                    ),
                )
            }
        }
        Ask.UNTIL -> DayBox(
            stringResource(R.string.repeat_until), event.until ?: event.start.toLocalDate(), first, words, { ask = null },
            Action(stringResource(R.string.for_ever)) { change(event.copy(until = null)) },
        ) { change(event.copy(until = it)) }
        Ask.REMINDER -> ChoiceBox(
            stringResource(R.string.reminder), Reminder.choices(event.allDay).map { it to words.reminder(it, event.allDay) }, event.reminder.fitting(event.allDay), { ask = null },
        ) {
            // Without a first one the second takes its place. For whole days it can be the same as the first: then it isn't there.
            val second = event.second.takeIf { second -> second.fitting(event.allDay) !in setOf(it, event.reminder.fitting(event.allDay)) } ?: Reminder.NEVER
            change(if (it == Reminder.NEVER) event.copy(reminder = second, second = Reminder.NEVER) else event.copy(reminder = it, second = second))
            if (it != Reminder.NEVER) hands.askForNotifications()
        }
        Ask.SECOND -> {
            val reminder = event.reminder.fitting(event.allDay)
            ChoiceBox(
                stringResource(R.string.second_reminder), Reminder.choices(event.allDay).filter { it != reminder }.map { it to words.reminder(it, event.allDay) },
                event.second.fitting(event.allDay).takeIf { it != reminder } ?: Reminder.NEVER, { ask = null },
            ) { change(event.copy(second = it)) }
        }
        Ask.CALENDAR -> ChoiceBox(stringResource(R.string.calendar), store.calendars.orEmpty().map { it.id to it.name }, event.calendar, { ask = null }) {
            isCalendarChosen = true
            change(event.copy(calendar = it))
        }
        Ask.LEAVE -> Question(stringResource(R.string.leave_title), stringResource(R.string.leave_text), stringResource(R.string.leave), { ask = null }, {
            ask = null
            onClose()
        })
        Ask.SAVE_WHICH -> {
            val canAll = whole == null || canMoveAll(whole, old.start.toLocalDate(), event)
            ActionBox(
                stringResource(R.string.which_title), stringResource(if (canAll) R.string.which_save else R.string.which_save_one), { ask = null },
                listOfNotNull(
                    cancel,
                    if (canAll) Action(stringResource(R.string.all_of_them)) { saveAll(event) } else null,
                    Action(stringResource(R.string.only_this), strong = true) { if (whole != null) saveOne(event, whole, old.start.toLocalDate()) else saveAll(event) },
                ),
            )
        }
        Ask.STOP -> Question(
            stringResource(R.string.stop_title), stringResource(R.string.stop_text, words.shortDay(event.start.toLocalDate())), stringResource(R.string.stop),
            { ask = null }, { saveAll(event) }, danger = true,
        )
    }
}

@Composable
private fun Form(
    hands: Hands, words: Words, late: List<Reminder>, event: Event, suggested: List<Event>, onTake: (Event) -> Unit, onChange: (Event) -> Unit, onAllDay: (Boolean) -> Unit, onDays: (Set<DayOfWeek>) -> Unit, onAsk: (Ask) -> Unit,
    nameProblem: String?, endProblem: String?, repeatProblem: String?, untilProblem: String?,
) {
    val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)
    Column(Modifier.page().padding(top = 12.dp, bottom = 32.dp), Arrangement.spacedBy(16.dp)) {
        val side = Modifier.padding(horizontal = SidePadding)
        // Also while one of the suggestions has the focus, for a keyboard with keys
        var isNaming by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        Column(side.onFocusChanged { isNaming = it.hasFocus }, Arrangement.spacedBy(8.dp)) {
            LineField(event.name, { onChange(event.copy(name = it.take(MOST_NAME))) }, stringResource(R.string.name), problem = nameProblem, keyboard = sentences)
            if (isNaming && suggested.isNotEmpty()) {
                Suggestions(suggested, hands.app.store.calendars.orEmpty()) {
                    onTake(it)
                    // The name is complete: the keyboard makes room for the rest
                    focus.clearFocus()
                }
            }
        }
        Setting(R.string.all_day, null, event.allDay, onAllDay)
        Row(side, Arrangement.spacedBy(12.dp)) {
            ChooseField(words.day(event.start.toLocalDate()), stringResource(R.string.starts), Modifier.weight(1f)) { onAsk(Ask.START_DAY) }
            if (!event.allDay) TimeField(words.time(event.start), stringResource(R.string.start_time)) { onAsk(Ask.START_TIME) }
        }
        Row(side, Arrangement.spacedBy(12.dp)) {
            ChooseField(words.day(event.end.toLocalDate()), stringResource(R.string.ends), Modifier.weight(1f), problem = endProblem) { onAsk(Ask.END_DAY) }
            if (!event.allDay) TimeField(words.time(event.end), stringResource(R.string.end_time)) { onAsk(Ask.END_TIME) }
        }
        ChooseField(words.repeat(event.repeat, event.every), stringResource(R.string.repeat), side, problem = repeatProblem) { onAsk(Ask.REPEAT) }
        if (event.repeat == Repeat.WEEK) DaysField(event.days, hands.app.settings.firstDay, words, side, onDays)
        if (event.repeat != Repeat.NEVER) {
            ChooseField(event.until?.let { words.fullDay(it) } ?: stringResource(R.string.for_ever), stringResource(R.string.repeat_until), side, problem = untilProblem) { onAsk(Ask.UNTIL) }
        }
        val reminder = event.reminder.fitting(event.allDay)
        val lateNote = stringResource(if (event.repeat == Repeat.NEVER) R.string.too_late else R.string.too_late_once)
        ChooseField(words.reminder(reminder, event.allDay), stringResource(R.string.reminder), side, note = lateNote.takeIf { reminder in late }) { onAsk(Ask.REMINDER) }
        if (reminder != Reminder.NEVER) {
            val second = event.second.fitting(event.allDay).takeIf { it != reminder } ?: Reminder.NEVER
            ChooseField(words.reminder(second, event.allDay), stringResource(R.string.second_reminder), side, note = lateNote.takeIf { second in late }) { onAsk(Ask.SECOND) }
            RemindersOff(hands)
        }
        val calendars = hands.app.store.calendars.orEmpty()
        // With only one there is nothing to choose
        if (calendars.size > 1) {
            val mine = calendars.firstOrNull { it.id == event.calendar } ?: calendars.first()
            ChooseField(mine.name, stringResource(R.string.calendar), side, square = Color(mine.color)) { onAsk(Ask.CALENDAR) }
        }
        LineField(event.place, { onChange(event.copy(place = it.take(MOST_NAME))) }, stringResource(R.string.place), side, keyboard = sentences)
        LineField(
            event.note, { onChange(event.copy(note = it.take(MOST_NOTE))) }, stringResource(R.string.note), side,
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), lines = true,
        )
    }
}

// Beside the day. The label above belongs to both.
@Composable
private fun TimeField(time: String, label: String, onClick: () -> Unit) = ChooseField(time, label, Modifier.width(IntrinsicSize.Max), label = " ", onClick = onClick)

// Read again when the user comes back from Android's settings or from its question
@Composable
fun RemindersOff(hands: Hands) {
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val canShow = remember(life) { hands.app.reminders.canShow }
    if (!canShow) Notice(stringResource(R.string.reminders_off), Action(stringResource(R.string.change)) { hands.openNotificationSettings() })
}
