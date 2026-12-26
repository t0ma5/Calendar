// Work, Family: names and colors, and which ones are shown
package calendar.app.ui

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import calendar.app.R
import calendar.app.data.CalendarColors
import calendar.app.data.EventCalendar
import calendar.app.data.MOST_NAME
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// In the order of CalendarColors
private val ColorNames = listOf(
    R.string.color_blue, R.string.color_red, R.string.color_green, R.string.color_orange, R.string.color_purple, R.string.color_teal, R.string.color_pink, R.string.color_gray,
)

@Composable
fun CalendarsPage(hands: Hands, onClose: () -> Unit) {
    val store = hands.app.store
    val context = LocalContext.current
    val calendars = store.calendars.orEmpty()
    // The number of the one in the box, 0 = a new one, null = no box
    var edited by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleted by rememberSaveable { mutableStateOf<Long?>(null) }

    fun change(failed: Int, work: suspend () -> Unit) {
        edited = null
        deleted = null
        hands.app.scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Calendar", "Calendar not changed", e)
                hands.messages.show(context.getString(failed))
            }
        }
    }

    ToolScreen(stringResource(R.string.calendars), onClose, { IconAction(R.drawable.ic_add, stringResource(R.string.new_calendar), { edited = 0 }) }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.page().padding(bottom = 24.dp)) {
                for (calendar in calendars) {
                    CalendarRow(calendar, { edited = calendar.id }) { change(R.string.not_saved) { store.put(calendar.copy(isShown = it)) } }
                }
                HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = MaterialTheme.colorScheme.outlineVariant)
                Text(stringResource(R.string.calendars_note), Modifier.padding(SidePadding), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    edited?.let { id ->
        val calendar = calendars.firstOrNull { it.id == id }
        CalendarBox(calendar, calendars, { edited = null }, { change(R.string.not_saved) { store.put(it) } }) {
            if (calendar == null) return@CalendarBox
            if (store.events.any { it.calendar == id }) {
                edited = null
                deleted = id
            } else {
                // Nothing is lost with it, so it can come back
                change(R.string.not_deleted) {
                    store.deleteCalendar(id)
                    hands.messages.show(context.getString(R.string.calendar_deleted), undo = { change(R.string.not_saved) { store.put(calendar) } })
                }
            }
        }
    }
    calendars.firstOrNull { it.id == deleted }?.let { calendar ->
        val count = store.events.count { it.calendar == calendar.id }
        Question(
            stringResource(R.string.delete_calendar_title, calendar.name), pluralStringResource(R.plurals.delete_calendar_text, count, count), stringResource(R.string.delete),
            { deleted = null },
            {
                change(R.string.not_deleted) {
                    // An "Undo" that is still open could belong to one of its events
                    hands.messages.clear()
                    store.deleteCalendar(calendar.id)
                }
            },
            danger = true,
        )
    }
}

@Composable
private fun CalendarRow(calendar: EventCalendar, onEdit: () -> Unit, onShow: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column {
        HorizontalDivider(Modifier.padding(horizontal = SidePadding), color = scheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(start = SidePadding, end = SidePadding - 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClick = onEdit).heightIn(min = 56.dp).padding(vertical = 12.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).background(Color(calendar.color)))
                Text(calendar.name, Modifier.weight(1f), if (calendar.isShown) scheme.onSurface else scheme.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
                if (!calendar.isShown) Caps(stringResource(R.string.hidden), Modifier.padding(end = 14.dp), MaterialTheme.typography.labelSmall, scheme.onSurfaceVariant)
            }
            CheckSquare(calendar.isShown, stringResource(R.string.show_calendar, calendar.name), onShow)
        }
    }
}

// calendar: null = a new one
@Composable
private fun CalendarBox(calendar: EventCalendar?, all: List<EventCalendar>, onClose: () -> Unit, onSave: (EventCalendar) -> Unit, onDelete: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(calendar?.name.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(calendar?.color ?: CalendarColors.firstOrNull { new -> all.none { it.color == new } } ?: CalendarColors.first()) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }

    fun save() {
        val clean = name.trim()
        problem = when {
            clean.isEmpty() -> R.string.type_name
            // A backup knows calendars by their names
            all.any { it.id != calendar?.id && it.name.equals(clean, ignoreCase = true) } -> R.string.name_taken
            else -> null
        }
        if (problem == null) onSave((calendar ?: EventCalendar(0, "", 0)).copy(name = clean, color = color))
    }

    ActionBox(
        stringResource(if (calendar == null) R.string.new_calendar else R.string.edit_calendar), null, onClose,
        listOfNotNull(
            // The last one stays: events need a place
            if (calendar != null && all.size > 1) Action(stringResource(R.string.delete), danger = true, onClick = onDelete) else null,
            Action(stringResource(R.string.cancel), onClick = onClose),
            Action(stringResource(R.string.save), strong = true, onClick = ::save),
        ),
    ) {
        LineField(
            name,
            {
                name = it.replace('\n', ' ').take(MOST_NAME)
                problem = null
            },
            stringResource(R.string.name), problem = problem?.let { stringResource(it) },
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), onDone = ::save,
        )
        Text(stringResource(R.string.color), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        FlowRow {
            // One from a file can have a color of its own
            for (one in (CalendarColors + listOfNotNull(calendar?.color)).distinct()) {
                val label = stringResource(ColorNames.getOrElse(CalendarColors.indexOf(one)) { R.string.color_own })
                val border = if (one == color) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.background
                Box(
                    Modifier.selectable(one == color, role = Role.RadioButton) { color = one }.semantics { contentDescription = label }.size(48.dp).padding(6.dp).border(2.dp, border).padding(6.dp)
                        .background(Color(one)),
                )
            }
        }
    }
}
