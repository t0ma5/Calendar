// An event to look at. Changing and deleting it begin here.
package calendar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import calendar.app.R
import calendar.app.data.Link
import calendar.app.data.Occurrence
import calendar.app.data.Repeat
import calendar.app.data.Store
import calendar.app.data.Words
import calendar.app.data.links
import calendar.app.data.placeLinks
import java.time.LocalDate

// How it is on the day that was opened. If it isn't on this day any more, on the nearest one.
fun occurrence(page: Page, store: Store, today: LocalDate): Occurrence? {
    val event = store.event(page.id) ?: return null
    return page.day?.let { event.occurrenceOn(it) } ?: event.nearest(today)
}

@Composable
fun ShowPage(hands: Hands, words: Words, page: Page, onClose: () -> Unit, onCopy: (LocalDate) -> Unit, onEdit: (LocalDate) -> Unit) {
    val app = hands.app
    val store = app.store
    var isDeleting by rememberSaveable { mutableStateOf(false) }
    var isSharing by rememberSaveable { mutableStateOf(false) }
    val isReady = store.calendars != null
    val one = remember(store.events, isReady, page, words.today) { if (isReady) occurrence(page, store, words.today) else null }

    LaunchedEffect(Unit) {
        app.reminders.hide(page.id)
        if (!store.ready()) {
            hands.messages.show(app.getString(R.string.cant_read))
            onClose()
        }
    }
    // A notification or the widget can be older than the last change
    LaunchedEffect(isReady, one == null) {
        if (isReady && one == null) {
            hands.messages.show(app.getString(R.string.event_gone))
            onClose()
        }
    }

    // day: only this one, null = all of them
    fun delete(shown: Occurrence, day: LocalDate?) {
        isDeleting = false
        hands.delete(shown.event, day)
        onClose()
    }

    ToolScreen(stringResource(R.string.event), onClose, {
        if (one != null) {
            IconAction(R.drawable.ic_edit, stringResource(R.string.edit), { onEdit(one.day) })
            IconAction(R.drawable.ic_delete, stringResource(R.string.delete), { if (one.event.repeat != Repeat.NEVER) isDeleting = true else delete(one, null) })
            MenuAction(R.drawable.ic_more, stringResource(R.string.more)) {
                listOf(
                    Choice(R.string.copy) { onCopy(one.day) },
                    Choice(R.string.share) { if (one.event.repeat != Repeat.NEVER) isSharing = true else hands.share(one, all = true) },
                )
            }
        }
    }) {
        if (one != null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Facts(hands, store, one, words)
            }
        }
    }

    if (isSharing && one != null) {
        fun share(all: Boolean) {
            isSharing = false
            hands.share(one, all)
        }
        ActionBox(
            stringResource(R.string.which_title), stringResource(R.string.which_share), { isSharing = false },
            listOf(
                Action(stringResource(R.string.cancel)) { isSharing = false },
                Action(stringResource(R.string.all_of_them)) { share(all = true) },
                Action(stringResource(R.string.only_this), strong = true) { share(all = false) },
            ),
        )
    }
    if (isDeleting && one != null) {
        ActionBox(
            stringResource(R.string.which_title), stringResource(R.string.which_delete), { isDeleting = false },
            listOf(
                Action(stringResource(R.string.cancel)) { isDeleting = false },
                Action(stringResource(R.string.all_of_them), danger = true) { delete(one, null) },
                Action(stringResource(R.string.only_this), strong = true, danger = true) { delete(one, one.day) },
            ),
        )
    }
}

// Underlined, as there is no color for links
@Composable
private fun linked(text: String, links: List<Link>, onOpen: (Link) -> Unit): AnnotatedString {
    val focus = MaterialTheme.colorScheme.outlineVariant
    return remember(text, links, focus) {
        val line = SpanStyle(textDecoration = TextDecoration.Underline)
        val styles = TextLinkStyles(line, focusedStyle = line.copy(background = focus))
        buildAnnotatedString {
            append(text)
            for (link in links) addLink(LinkAnnotation.Clickable(link.target, styles) { onOpen(link) }, link.range.first, link.range.last + 1)
        }
    }
}

// What is not set is left out
@Composable
private fun Facts(hands: Hands, store: Store, one: Occurrence, words: Words) {
    val event = one.event
    Column(Modifier.page().padding(horizontal = SidePadding).padding(top = 12.dp, bottom = 32.dp), Arrangement.spacedBy(20.dp)) {
        SelectionContainer {
            Text(words.name(event), Modifier.semantics { heading() }, MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
        }
        Fact(stringResource(R.string.moment), words.moment(one))
        if (event.repeat != Repeat.NEVER) {
            Fact(stringResource(R.string.repeat), words.repeat(event))
            event.until?.let { Fact(stringResource(R.string.repeat_until), words.fullDay(it)) }
        }
        if (event.reminders.isNotEmpty()) Fact(stringResource(if (event.reminders.size > 1) R.string.reminders else R.string.reminder), words.reminders(event))
        val calendars = store.calendars.orEmpty()
        // With only one there is nothing to tell apart
        if (calendars.size > 1) calendars.firstOrNull { it.id == event.calendar }?.let { Fact(stringResource(R.string.calendar), it.name, Color(it.color)) }
        val inPlace = remember(event.place) { placeLinks(event.place) }
        val inNote = remember(event.note) { links(event.note) }
        if (event.place.isNotEmpty()) SelectionContainer { Fact(stringResource(R.string.place), linked(event.place, inPlace, hands::open)) }
        if (event.note.isNotEmpty()) SelectionContainer { Fact(stringResource(R.string.note), linked(event.note, inNote, hands::open)) }
    }
}

@Composable
private fun Fact(label: String, value: String, square: Color? = null) = Fact(label, AnnotatedString(value), square)

@Composable
private fun Fact(label: String, value: AnnotatedString, square: Color? = null) {
    val colors = MaterialTheme.colorScheme
    // A screen reader says both together
    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
        Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (square != null) Box(Modifier.size(12.dp).background(square))
            Text(value, color = colors.onSurface, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
