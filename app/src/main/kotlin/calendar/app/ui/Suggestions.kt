// Events with the same name from before, below the name that is being typed
package calendar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import calendar.app.R
import calendar.app.data.Event
import calendar.app.data.EventCalendar

// calendars: with only one its color says nothing
@Composable
fun Suggestions(found: List<Event>, calendars: List<EventCalendar>, onTake: (Event) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val use = stringResource(R.string.use_again)
    Column(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant)) {
        found.forEachIndexed { i, event ->
            if (i > 0) HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = use, role = Role.Button) { onTake(event) }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                val color = calendars.takeIf { it.size > 1 }?.firstOrNull { it.id == event.calendar }?.color
                if (color != null) Box(Modifier.size(12.dp).background(Color(color)))
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(event.name, color = colors.onSurface, overflow = TextOverflow.Ellipsis, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                    if (event.place.isNotBlank()) {
                        Text(event.place, color = colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
