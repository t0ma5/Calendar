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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import calendar.app.data.changeAll
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Texts are what Android can keep when it stops the app. The days that are left out are read again.
private fun pack(event: Event) = listOf(
    event.id.toString(), event.uid, event.calendar.toString(), event.name, event.place, event.note, event.start.toString(), event.end.toString(),
    event.allDay.toString(), event.repeat.name, event.until?.toString().orEmpty(), event.reminder.name,
)

private fun unpack(texts: List<String>) = Event(
    texts[0].toLong(), texts[1], texts[2].toLong(), texts[3], texts[4], texts[5], LocalDateTime.parse(texts[6]), LocalDateTime.parse(texts[7]),
    texts[8].toBoolean(), Repeat.valueOf(texts[9]), texts[10].ifEmpty { null }?.let { LocalDate.parse(it) }, reminder = Reminder.valueOf(texts[11]),
)

// Nothing is kept for an empty list
private val EventSaver = listSaver<Event?, String>({ event -> event?.let(::pack).orEmpty() }, { texts -> unpack(texts) })

// What was there before is read again from the database, so a long note isn't kept twice. Only a new event isn't in there.
private val BeforeSaver = listSaver<Event?, String>(
    { event -> if (event == null || event.id != 0L) emptyList() else pack(event) },
    { texts -> unpack(texts) },
)

private enum class Ask { START_DAY, START_TIME, END_DAY, END_TIME, REPEAT, UNTIL, REMINDER, CALENDAR, LEAVE, SAVE_WHICH, STOP, DELETE_WHICH }

// An hour long, on the chosen day at the next full hour
private fun newEvent(page: Page, store: Store, settings: Settings): Event {
    val now = LocalDateTime.now()
    val start = (page.day ?: now.toLocalDate()).atTime(page.time ?: LocalTime.of(minOf(now.hour + 1, LAST_HOUR), 0))
    val calendars = store.calendars.orEmpty()
    val calendar = calendars.firstOrNull { it.id == settings.lastCalendar && it.isShown } ?: calendars.firstOrNull { it.isShown } ?: calendars.first()
    return Event(calendar = calendar.id, start = start, end = start.plusHours(1), reminder = settings.reminder)
}

// How it is on the day that was opened. If it isn't on this day any more, on the nearest one.
private fun occurrence(page: Page, store: Store, today: LocalDate): Occurrence? {
    val event = store.event(page.id) ?: return null
    return page.day?.let { event.occurrenceOn(it) } ?: event.nearest(today)
}

// onSaved: the day where the event is now
@Composable
fun EventPage(hands: Hands, words: Words, page: Page, onClose: () -> Unit, onSaved: (LocalDate) -> Unit) {
    val app = hands.app
    val store = app.store
    val context = LocalContext.current
    // As it was when the page was opened, and as it is typed now
    var before by rememberSaveable(stateSaver = BeforeSaver) { mutableStateOf<Event?>(null) }
    var typed by rememberSaveable(stateSaver = EventSaver) { mutableStateOf<Event?>(null) }
    // An old notification can ask for a day that isn't there any more, so this may be another one than that of the page
    var opened by rememberSaveable { mutableStateOf<LocalDate?>(null) }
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
        val start = if (!isReady) null else if (isNew) newEvent(page, store, app.settings) else occurrence(opened?.let { page.copy(day = it) } ?: page, store, words.today)?.let { it.event.copy(start = it.start, end = it.end) }
        // Moved meanwhile on a page above this one: what was typed belongs to a day that isn't there any more
        val isMoved = isBack && start != null && start.repeat != Repeat.NEVER && start.start.toLocalDate() != opened
        if (start == null || isMoved) {
            hands.messages.show(context.getString(if (isReady) R.string.event_gone else R.string.cant_read))
            onClose()
            return@LaunchedEffect
        }
        before = start
        opened = start.start.toLocalDate()
        if (!isBack) typed = start
    }

    val event = typed
    val old = before
    // The day that was opened, as it was. The event itself may begin long before it.
    val whole = store.event(page.id)
    val isChanged = event != null && old != null && event.copy(skipped = emptySet(), saved = 0) != old.copy(skipped = emptySet(), saved = 0)

    fun close() {
        if (isSaving) return
        if (isChanged) ask = Ask.LEAVE else onClose()
    }

    // In the scope of the app: it is saved also if the app is left now
    fun write(day: LocalDate, work: suspend () -> Unit) {
        ask = null
        isSaving = true
        app.scope.launch {
            try {
                work()
                if (page.id != 0L) app.reminders.hide(page.id)
                onSaved(day)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The page stays with everything that was typed
                Log.w("Calendar", "Not saved", e)
                hands.messages.show(context.getString(R.string.not_saved))
            } finally {
                isSaving = false
            }
        }
    }

    fun ready(now: Event) = now.copy(name = now.name.trim(), place = now.place.trim(), note = now.note.trim(), saved = System.currentTimeMillis())

    fun saveAll(now: Event) = write(now.start.toLocalDate()) {
        val shownBefore = old?.let { Occurrence(it, it.start) }
        store.put(if (whole == null || shownBefore == null) ready(now).tidy() else changeAll(whole, shownBefore, ready(now)))
        if (isNew) app.settings.lastCalendar = now.calendar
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
            // How it repeats can only be changed for all of them
            event.repeat != whole.repeat || event.until != whole.until -> saveAll(event)
            else -> ask = Ask.SAVE_WHICH
        }
    }

    // Without what was there before nothing can be saved: a series would lose its first days
    val canSave = !isSaving && old != null
    ToolScreen(stringResource(if (isNew) R.string.new_event else R.string.event), ::close, {
        if (whole != null && old != null) {
            IconAction(R.drawable.ic_delete, stringResource(R.string.delete), {
                if (whole.repeat != Repeat.NEVER) {
                    ask = Ask.DELETE_WHICH
                } else {
                    hands.delete(whole, null)
                    onClose()
                }
            }, enabled = !isSaving)
        }
        if (event != null) IconAction(R.drawable.ic_check, stringResource(R.string.save), ::save, enabled = canSave)
    }) {
        if (event != null) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Form(hands, words, event, { typed = it }, { ask = it }, nameProblem.takeIf { isChecked }, endProblem, repeatProblem, untilProblem)
            }
        }
    }
    if (event == null || old == null) return

    fun change(now: Event) {
        typed = now
        ask = null
    }

    // The end goes along, so the event stays as long as it is
    fun startAt(start: LocalDateTime) = change(event.copy(start = start, end = start.plus(Duration.between(event.start, event.end))))

    val first = app.settings.firstDay
    val cancel = Action(stringResource(R.string.cancel)) { ask = null }
    when (ask) {
        null -> Unit
        Ask.START_DAY -> DayBox(stringResource(R.string.starts), event.start.toLocalDate(), first, words, { ask = null }) { startAt(it.atTime(event.start.toLocalTime())) }
        Ask.START_TIME -> TimeBox(stringResource(R.string.start_time), event.start.toLocalTime(), { ask = null }) { startAt(event.start.toLocalDate().atTime(it)) }
        Ask.END_DAY -> DayBox(stringResource(R.string.ends), event.end.toLocalDate(), first, words, { ask = null }) { change(event.copy(end = it.atTime(event.end.toLocalTime()))) }
        Ask.END_TIME -> TimeBox(stringResource(R.string.end_time), event.end.toLocalTime(), { ask = null }) { change(event.copy(end = event.end.toLocalDate().atTime(it))) }
        Ask.REPEAT -> ChoiceBox(stringResource(R.string.repeat), Repeat.entries.map { it to words.repeat(it) }, event.repeat, { ask = null }) {
            change(event.copy(repeat = it, until = event.until.takeIf { _ -> it != Repeat.NEVER }))
        }
        Ask.UNTIL -> DayBox(
            stringResource(R.string.repeat_until), event.until ?: event.start.toLocalDate(), first, words, { ask = null },
            Action(stringResource(R.string.for_ever)) { change(event.copy(until = null)) },
        ) { change(event.copy(until = it)) }
        Ask.REMINDER -> ChoiceBox(
            stringResource(R.string.reminder), Reminder.choices(event.allDay).map { it to words.reminder(it, event.allDay) }, event.reminder.fitting(event.allDay), { ask = null },
        ) {
            change(event.copy(reminder = it))
            if (it != Reminder.NEVER) hands.askForNotifications()
        }
        Ask.CALENDAR -> ChoiceBox(stringResource(R.string.calendar), store.calendars.orEmpty().map { it.id to it.name }, event.calendar, { ask = null }) { change(event.copy(calendar = it)) }
        Ask.LEAVE -> Question(stringResource(R.string.leave_title), stringResource(R.string.leave_text), stringResource(R.string.leave), { ask = null }, {
            ask = null
            onClose()
        })
        Ask.SAVE_WHICH -> ActionBox(
            stringResource(R.string.which_title), stringResource(R.string.which_save), { ask = null },
            listOf(
                cancel,
                Action(stringResource(R.string.all_of_them)) { saveAll(event) },
                Action(stringResource(R.string.only_this), strong = true) { if (whole != null) saveOne(event, whole, old.start.toLocalDate()) else saveAll(event) },
            ),
        )
        Ask.STOP -> Question(
            stringResource(R.string.stop_title), stringResource(R.string.stop_text, words.shortDay(event.start.toLocalDate())), stringResource(R.string.stop),
            { ask = null }, { saveAll(event) }, danger = true,
        )
        Ask.DELETE_WHICH -> {
            fun delete(day: LocalDate?) {
                ask = null
                whole?.let { hands.delete(it, day) }
                onClose()
            }
            ActionBox(
                stringResource(R.string.which_title), stringResource(R.string.which_delete), { ask = null },
                listOf(
                    cancel,
                    Action(stringResource(R.string.all_of_them), danger = true) { delete(null) },
                    Action(stringResource(R.string.only_this), strong = true, danger = true) { delete(old.start.toLocalDate()) },
                ),
            )
        }
    }
}

@Composable
private fun Form(
    hands: Hands, words: Words, event: Event, onChange: (Event) -> Unit, onAsk: (Ask) -> Unit,
    nameProblem: String?, endProblem: String?, repeatProblem: String?, untilProblem: String?,
) {
    val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)
    Column(Modifier.page().padding(top = 12.dp, bottom = 32.dp), Arrangement.spacedBy(16.dp)) {
        val side = Modifier.padding(horizontal = SidePadding)
        LineField(event.name, { onChange(event.copy(name = it.take(MOST_NAME))) }, stringResource(R.string.name), side, problem = nameProblem, keyboard = sentences)
        Setting(R.string.all_day, null, event.allDay) { onChange(event.withAllDay(it)) }
        Row(side, Arrangement.spacedBy(12.dp)) {
            ChooseField(words.day(event.start.toLocalDate()), stringResource(R.string.starts), Modifier.weight(1f)) { onAsk(Ask.START_DAY) }
            if (!event.allDay) TimeField(words.time(event.start), stringResource(R.string.start_time)) { onAsk(Ask.START_TIME) }
        }
        Row(side, Arrangement.spacedBy(12.dp)) {
            ChooseField(words.day(event.end.toLocalDate()), stringResource(R.string.ends), Modifier.weight(1f), problem = endProblem) { onAsk(Ask.END_DAY) }
            if (!event.allDay) TimeField(words.time(event.end), stringResource(R.string.end_time)) { onAsk(Ask.END_TIME) }
        }
        ChooseField(words.repeat(event.repeat), stringResource(R.string.repeat), side, problem = repeatProblem) { onAsk(Ask.REPEAT) }
        if (event.repeat != Repeat.NEVER) {
            ChooseField(event.until?.let { words.fullDay(it) } ?: stringResource(R.string.for_ever), stringResource(R.string.repeat_until), side, problem = untilProblem) { onAsk(Ask.UNTIL) }
        }
        val reminder = event.reminder.fitting(event.allDay)
        ChooseField(words.reminder(reminder, event.allDay), stringResource(R.string.reminder), side) { onAsk(Ask.REMINDER) }
        if (reminder != Reminder.NEVER) RemindersOff(hands)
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

private const val LAST_HOUR = 23

// Read again when the user comes back from Android's settings or from its question
@Composable
fun RemindersOff(hands: Hands) {
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val canShow = remember(life) { hands.app.reminders.canShow }
    if (!canShow) Notice(stringResource(R.string.reminders_off), Action(stringResource(R.string.change)) { hands.openNotificationSettings() })
}
