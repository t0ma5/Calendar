package calendar.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.IntentCompat
import androidx.test.platform.app.InstrumentationRegistry
import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import calendar.app.data.upcoming
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Runs the real app without a phone, and saves pictures of it in build/screenshots
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h740dp-xhdpi")
class ScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = rule.activity.application as CalendarApp
    private val today: LocalDate = LocalDate.now()

    // What the app does in the background comes back to the main thread, which is this one: it must get its turn
    private fun waitFor(condition: () -> Boolean) {
        rule.waitUntil(20_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
        rule.waitForIdle()
    }

    private fun isThere(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun press(label: String) = rule.onNodeWithContentDescription(label).performClick()
    private fun pressText(text: String) = rule.onNode(hasText(text) and hasClickAction()).performClick()
    private fun field(label: String) = rule.onNode(hasContentDescription(label) and hasSetTextAction())

    private fun hasLabel(label: String) = rule.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty()

    // From the page that shows an event to the one that changes it
    private fun edit() {
        waitFor { hasLabel("Edit") }
        press("Edit")
        waitFor { isThere("Edit event") && isThere("Name") }
    }

    private fun ready() = waitFor { app.store.calendars != null }

    private fun fill() {
        ready()
        rule.runOnUiThread {
            app.scope.launch {
                val work = app.store.put(EventCalendar(0, "Work", 0xFFC85A54.toInt()))
                val mine = app.store.calendars!!.first().id
                app.store.put(Event(uid = "1", calendar = mine, name = "Dentist", place = "Hämeenkatu 1", note = "Bring the insurance card", start = today.atTime(10, 0), end = today.atTime(11, 0)))
                app.store.put(Event(uid = "2", calendar = work, name = "Meeting", start = today.atTime(10, 30), end = today.atTime(12, 0), repeat = Repeat.WEEK))
                app.store.put(Event(uid = "3", calendar = mine, name = "Holiday", start = today.atStartOfDay(), end = today.plusDays(2).atStartOfDay(), allDay = true))
            }
        }
        waitFor { app.store.events.size == 3 }
    }

    private fun picture(name: String): Bitmap {
        rule.waitForIdle()
        val file = File(System.getProperty("screenshots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        // The window in front, for example a menu
        return rule.runOnUiThread<Bitmap> { save(WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 }, file) }
    }

    private fun save(view: View, file: File): Bitmap {
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image
    }

    // The widget as a home screen would show it
    private fun widget(name: String, height: Int, rows: Int): View {
        val file = File(System.getProperty("screenshots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        return rule.runOnUiThread<View> {
            val frame = FrameLayout(rule.activity)
            val next = upcoming(app.store.shown, today.atTime(10, 45), rows)
            frame.addView(app.widget.views(next, today).apply(rule.activity, frame))
            val size = rule.activity.resources.displayMetrics.density
            frame.measure(View.MeasureSpec.makeMeasureSpec((328 * size).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((height * size).toInt(), View.MeasureSpec.EXACTLY))
            frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
            save(frame, file)
            frame
        }
    }

    @Test
    fun monthAndSearch() {
        fill()
        waitFor { isThere("Dentist") }
        picture("month")
        press("Search")
        field("Search").performTextInput("meet")
        rule.waitForIdle()
        picture("search")
        rule.onNodeWithText("Meeting").assertExists()
        rule.onNodeWithText("Dentist").assertDoesNotExist()
        // Only in the note: the row shows that piece
        rule.onNode(hasSetTextAction()).performTextReplacement("card")
        waitFor { isThere("Bring the insurance card") }
        rule.onNodeWithText("Dentist").assertExists()
        picture("search-note")
        press("Close search")
        rule.onNodeWithText("Dentist").assertExists()
    }

    // The pictures in the README: a week as people have it
    @Test
    fun readme() {
        ready()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        rule.runOnUiThread {
            app.settings.weekStart = 1
            app.scope.launch {
                val mine = app.store.calendars!!.first().id
                val work = app.store.put(EventCalendar(0, "Work", 0xFFC85A54.toInt()))
                val family = app.store.put(EventCalendar(0, "Family", 0xFF5C9460.toInt()))
                suspend fun add(calendar: Long, name: String, day: LocalDate, from: Int, to: Int, repeat: Repeat = Repeat.NEVER, place: String = "") = app.store.put(
                    Event(uid = name + day, calendar = calendar, name = name, place = place, start = day.atTime(from, 0), end = day.atTime(to, 0), repeat = repeat, reminder = Reminder.HOUR),
                )
                add(work, "Team", monday.minusWeeks(4), 9, 10, Repeat.WEEK)
                add(work, "Plan", monday.plusDays(3), 13, 15)
                add(family, "Swim", monday.minusWeeks(4).plusDays(1), 16, 17, Repeat.WEEK)
                app.store.put(
                    Event(
                        uid = "choir", calendar = mine, name = "Choir", place = "Music school", note = "Bring the blue folder and something to drink.",
                        start = monday.minusWeeks(4).plusDays(2).atTime(15, 0), end = monday.minusWeeks(4).plusDays(2).atTime(17, 0),
                        repeat = Repeat.WEEK, weekdays = setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), reminder = Reminder.DAY, second = Reminder.HOUR,
                    ),
                )
                add(mine, "Gym", monday.plusDays(4), 8, 9)
                add(mine, "Coffee", today, 11, 12, place = "Library")
                add(family, "Cinema", today, 15, 17)
                app.store.put(Event(uid = "trip", calendar = family, name = "Trip", start = monday.plusWeeks(1).atStartOfDay(), end = monday.plusWeeks(1).plusDays(2).atStartOfDay(), allDay = true))
            }
        }
        waitFor { app.store.events.size == 8 && isThere("Coffee") }
        picture("readme-month")
        pressText("Week")
        picture("readme-week")
        pressText("Month")
        widget("readme-widget", 264, 4)
        press("New event")
        waitFor { isThere("Name") }
        field("Name").performTextInput("C")
        rule.onNode(hasText("C") and hasSetTextAction()).performTextReplacement("Co")
        waitFor { isThere("Library") }
        picture("readme-names")
        press("Back")
        pressText("Leave")
        waitFor { hasLabel("Menu") }
        // The event with most to show
        press("Search")
        field("Search").performTextInput("choir")
        waitFor { rule.onAllNodes(hasText("Music school", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("Choir") and hasClickAction()).performClick()
        waitFor { hasLabel("Edit") }
        picture("readme-event")
        edit()
        picture("readme-edit")
        press("Back")
        press("Back")
        press("Close search")
        rule.runOnUiThread { app.settings.light = true }
        picture("readme-light")
    }

    // Material draws icons in black if the theme doesn't say otherwise
    @Test
    fun iconsCanBeSeenOnTheDarkBar() {
        ready()
        val area = rule.onNodeWithContentDescription("Menu").fetchSemanticsNode().boundsInRoot
        val image = picture("icons-dark")
        val isBright = (area.left.toInt() until area.right.toInt()).any { x ->
            (area.top.toInt() until area.bottom.toInt()).any { y -> android.graphics.Color.red(image.getPixel(x, y)) > 200 }
        }
        assertTrue(isBright)
    }

    private fun name(day: DayOfWeek) = day.name.lowercase().replaceFirstChar { it.uppercase() }

    @Test
    fun newEvent() {
        ready()
        press("New event")
        waitFor { isThere("Name") }
        press("Save")
        // Nothing is typed yet
        rule.onNodeWithText("Type a name first").assertExists()
        field("Name").performTextInput("Choir")
        picture("event")
        // The clock says 8:15 now
        rule.onNode(hasContentDescription("Time it starts", substring = true)).performClick()
        field("Hour").performTextInput("08")
        field("Minutes").performTextInput("15")
        picture("time")
        pressText("Choose")
        rule.onNode(hasContentDescription("Repeat", substring = true)).performScrollTo().performClick()
        picture("repeat")
        pressText("Every 2 weeks")
        rule.onNode(hasContentDescription(name(today.dayOfWeek.plus(1)))).performScrollTo().performClick()
        picture("days")
        press("Save")
        waitFor { app.store.events.size == 1 }
        val event = app.store.events.single()
        assertEquals(today.atTime(8, 15), event.start)
        assertEquals(today.atTime(9, 15), event.end)
        assertEquals(Repeat.WEEK to 2, event.repeat to event.every)
        assertEquals(setOf(today.dayOfWeek, today.dayOfWeek.plus(1)), event.weekdays)
        assertEquals(Reminder.NEVER, event.reminder)
        waitFor { isThere("Choir") }
    }

    // A name from before fills in its place and calendar
    @Test
    fun suggestsNames() {
        fill()
        press("New event")
        waitFor { isThere("Name") }
        val start = app.store.events.size
        field("Name").performTextInput("mee")
        waitFor { isThere("Meeting") }
        rule.onNode(hasText("mee") and hasSetTextAction()).performTextReplacement("den")
        waitFor { isThere("Hämeenkatu 1") && !isThere("Meeting") }
        picture("suggestions")
        rule.onNode(hasText("Dentist") and hasClickAction() and !hasSetTextAction()).performClick()
        // The list is gone, only the field has the name
        waitFor { rule.onAllNodes(hasText("Dentist")).fetchSemanticsNodes().size == 1 }
        rule.onNode(hasText("Dentist") and hasSetTextAction()).assertExists()
        press("Save")
        waitFor { app.store.events.size == start + 1 }
        val new = app.store.events.last()
        assertEquals(listOf("Dentist", "Hämeenkatu 1", ""), listOf(new.name, new.place, new.note))
        assertEquals(app.store.events.first { it.uid == "1" }.calendar, new.calendar)
    }

    // Another name takes the place and the calendar of the first one away again, but not what was typed
    @Test
    fun suggestsAnotherName() {
        fill()
        press("New event")
        waitFor { isThere("Name") }
        fun take(typed: String, name: String) {
            rule.onNode(hasSetTextAction() and (if (typed == "den") hasContentDescription("Name") else hasText("Dentist"))).performTextReplacement(typed)
            waitFor { hasLabel("1 name from before") }
            rule.onNode(hasText(name) and hasClickAction() and !hasSetTextAction()).performClick()
            waitFor { !hasLabel("1 name from before") }
        }
        take("den", "Dentist")
        rule.onNode(hasText("Hämeenkatu 1") and hasSetTextAction()).assertExists()
        take("mee", "Meeting")
        rule.onNodeWithText("Hämeenkatu 1").assertDoesNotExist()
        field("Place").performScrollTo().performTextInput("Office")
        press("Save")
        waitFor { app.store.events.size == 4 }
        val new = app.store.events.last()
        assertEquals(listOf("Meeting", "Office"), listOf(new.name, new.place))
        assertEquals(app.store.events.first { it.uid == "2" }.calendar, new.calendar)
    }

    // The name of an event that is there already is only corrected
    @Test
    fun suggestsNothingForOldEvents() {
        fill()
        waitFor { isThere("Meeting") }
        pressText("Meeting")
        edit()
        rule.onNode(hasText("Meeting") and hasSetTextAction()).performTextReplacement("den")
        rule.waitForIdle()
        rule.onNodeWithText("Hämeenkatu 1").assertDoesNotExist()
    }

    // The icon of the app is held
    @Test
    fun newEventFromTheIcon() {
        ready()
        val shortcuts = app.getSystemService(ShortcutManager::class.java)
        waitFor { shortcuts.dynamicShortcuts.size == 1 }
        val new = shortcuts.dynamicShortcuts.single()
        assertEquals("New event", new.shortLabel.toString())
        val intent = new.intent!!
        // What is just being typed must stay
        assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, intent) }
        waitFor { isThere("New event") && isThere("Name") }
    }

    @Test
    fun leavingAsksFirst() {
        ready()
        press("New event")
        waitFor { isThere("Name") }
        field("Name").performTextInput("Choir")
        press("Back")
        rule.onNodeWithText("Leave without saving?").assertExists()
        picture("leave")
        pressText("Cancel")
        rule.onNodeWithText("Choir").assertExists()
    }

    @Test
    fun deleteAndUndo() {
        fill()
        waitFor { isThere("Dentist") }
        pressText("Dentist")
        waitFor { hasLabel("Delete") && isThere("Bring the insurance card") }
        press("Delete")
        waitFor { app.store.events.size == 2 && isThere("Undo") }
        rule.onNodeWithText("Dentist").assertDoesNotExist()
        rule.onNodeWithText("Undo").performClick()
        waitFor { app.store.events.size == 3 && isThere("Dentist") }
    }

    @Test
    fun onlyThisOne() {
        fill()
        waitFor { isThere("Meeting") }
        pressText("Meeting")
        edit()
        rule.onNode(hasText("Meeting") and hasSetTextAction()).performTextReplacement("Party")
        press("Save")
        rule.onNodeWithText("This event repeats").assertExists()
        picture("which")
        pressText("Only this one")
        waitFor { app.store.events.size == 4 }
        assertEquals(setOf(today), app.store.events.single { it.repeat == Repeat.WEEK }.skipped)
        assertEquals("Meeting", app.store.events.single { it.repeat == Repeat.WEEK }.name)
        // The page below shows the one that was changed
        waitFor { hasLabel("Edit") && isThere("Party") }
        press("Back")
        waitFor { hasLabel("Menu") }
    }

    @Test
    fun week() {
        fill()
        pressText("Week")
        rule.waitForIdle()
        picture("week")
        rule.onNode(hasContentDescription("Dentist", substring = true)).performClick()
        edit()
        rule.onNode(hasText("Dentist") and hasSetTextAction()).assertExists()
    }

    // "Add to calendar" in another app
    @Test
    fun fromAnotherApp() {
        ready()
        val begin = today.plusDays(3).atTime(19, 0)
        fun millis(hours: Long) = begin.plusHours(hours).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, "Concert").putExtra(CalendarContract.Events.EVENT_LOCATION, "Hall")
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millis(0)).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millis(2))
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, intent) }
        waitFor { isThere("New event") && isThere("Concert") }
        // Nothing is saved before the user says so
        assertTrue(app.store.events.isEmpty())
        press("Save")
        waitFor { app.store.events.size == 1 }
        val event = app.store.events.single()
        assertEquals(listOf("Concert", "Hall"), listOf(event.name, event.place))
        assertEquals(begin to begin.plusHours(2), event.start to event.end)
    }

    @Test
    fun showsAnEvent() {
        fill()
        waitFor { isThere("Meeting") }
        pressText("Meeting")
        waitFor { hasLabel("Edit") }
        assertTrue(isThere("Every week"))
        picture("show")
        press("Delete")
        rule.onNodeWithText("This event repeats").assertExists()
        pressText("Only this one")
        waitFor { app.store.events.first { it.name == "Meeting" }.skipped == setOf(today) }
        waitFor { hasLabel("Menu") }
    }

    private fun started(): Intent {
        var intent: Intent? = null
        waitFor {
            intent = shadowOf(rule.activity).nextStartedActivity
            intent != null
        }
        return intent!!
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun opensThePlaceAndShares() {
        fill()
        waitFor { isThere("Dentist") }
        pressText("Dentist")
        waitFor { hasLabel("Edit") }
        rule.onNodeWithText("Hämeenkatu 1", useUnmergedTree = true).performFirstLinkClick()
        assertEquals("geo:0,0?q=H%C3%A4meenkatu%201", started().dataString)
        press("More")
        picture("more")
        pressText("Share")
        val chooser = started()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        val file = IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("Dentist.ics", file.lastPathSegment)
        val text = app.contentResolver.openInputStream(file)!!.bufferedReader().use { it.readText() }
        assertTrue("SUMMARY:Dentist" in text && "CATEGORIES" !in text)
    }

    @Test
    fun copiesToAnotherDay() {
        fill()
        waitFor { isThere("Meeting") }
        pressText("Meeting")
        waitFor { hasLabel("Edit") }
        press("More")
        pressText("Make a copy")
        // The day comes first
        waitFor { isThere("New event") && hasLabel("Month after") }
        press("Month after")
        val day = today.withDayOfMonth(1).plusMonths(1).withDayOfMonth(15)
        val name = day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE, d MMMM" else "d MMMM uuuu", Locale.ENGLISH))
        rule.onNode(hasContentDescription(name)).performClick()
        waitFor { !hasLabel("Month after") }
        press("Save")
        waitFor { app.store.events.size == 4 }
        val copy = app.store.events.last()
        assertEquals(listOf("Meeting", Repeat.NEVER, day.atTime(10, 30), day.atTime(12, 0)), listOf(copy.name, copy.repeat, copy.start, copy.end))
        assertEquals(emptySet<LocalDate>(), app.store.events.single { it.repeat == Repeat.WEEK }.skipped)
        // The page below shows the copy
        waitFor { hasLabel("Edit") && !isThere("Every week") }
    }

    @Test
    fun saysWhenAReminderIsTooLate() {
        ready()
        val soon = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(5)
        fun millis(time: LocalDateTime) = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        rule.runOnUiThread {
            app.settings.reminder = Reminder.TEN_MINUTES
            val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, "Bus")
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millis(soon)).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millis(soon.plusHours(1)))
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, intent)
        }
        waitFor { isThere("Bus") && isThere("This time is over already, so nothing will come") }
        rule.onNodeWithText("This time is over already, so nothing will come").performScrollTo()
        picture("too-late")
        press("Save")
        waitFor { app.store.events.size == 1 && isThere("Saved, but the time of the reminder is over already") }
    }

    // It has rung, that is all
    @Test
    fun oldReminderIsNotTooLate() {
        ready()
        rule.runOnUiThread {
            app.scope.launch {
                val start = LocalDate.now().atTime(12, 0).minusDays(1)
                app.store.put(Event(uid = "1", calendar = app.store.calendars!!.first().id, name = "Trip", start = start, end = start.plusDays(2), reminder = Reminder.HALF_HOUR))
            }
        }
        waitFor { isThere("Trip") }
        pressText("Trip")
        edit()
        rule.onNode(hasContentDescription("Reminder: 30 minutes before")).assertExists()
        rule.onNodeWithText("This time is over already, so nothing will come").assertDoesNotExist()
    }

    @Test
    fun twoReminders() {
        ready()
        rule.runOnUiThread {
            app.settings.reminder = Reminder.HOUR
            app.settings.allDayReminder = Reminder.DAY
        }
        press("New event")
        waitFor { isThere("Name") }
        field("Name").performTextInput("Birthday")
        pressText("All day")
        rule.onNode(hasContentDescription("Reminder: The day before at 09:00")).assertExists()
        rule.onNode(hasContentDescription("Second reminder", substring = true)).performScrollTo().performClick()
        picture("second")
        pressText("On the day at 09:00")
        rule.onNode(hasContentDescription("Second reminder", substring = true)).performScrollTo()
        picture("reminders")
        press("Save")
        waitFor { app.store.events.size == 1 }
        assertEquals(Reminder.DAY to Reminder.START, app.store.events.single().let { it.reminder to it.second })
    }

    @Test
    fun homeScreen() {
        fill()
        val full = widget("widget", 200, 3)
        assertEquals("Holiday", full.findViewById<TextView>(R.id.widget_name).text.toString())
        assertEquals(3, full.findViewById<android.view.ViewGroup>(R.id.widget_rows).childCount)
        assertEquals(View.GONE, full.findViewById<View>(R.id.widget_empty).visibility)
        rule.runOnUiThread { app.settings.light = true }
        widget("widget-light", 200, 3)
        assertEquals(View.VISIBLE, widget("widget-empty", 110, 0).findViewById<View>(R.id.widget_empty).visibility)
    }

    @Test
    fun chooseADate() {
        ready()
        rule.onNodeWithText(today.format(DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH))).performClick()
        rule.waitForIdle()
        picture("date")
        press("Month after")
        // Two grids are there now, the one in the box is in front
        val day = today.withDayOfMonth(1).plusMonths(1).withDayOfMonth(15)
        val name = day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE, d MMMM" else "d MMMM uuuu", Locale.ENGLISH))
        rule.onNode(hasContentDescription(name)).performClick()
        waitFor { isThere(day.format(DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH))) }
        assertTrue(isThere(name))
    }

    @Test
    fun calendars() {
        fill()
        press("Menu")
        pressText("Calendars")
        waitFor { isThere("Work") }
        press("Show Work")
        waitFor { app.store.shown.size == 2 }
        picture("calendars")
        pressText("Work")
        rule.waitForIdle()
        picture("calendar")
        pressText("Delete")
        rule.onNodeWithText("Delete “Work”?").assertExists()
        pressText("Delete")
        waitFor { app.store.calendars!!.size == 1 }
        assertEquals(2, app.store.events.size)
    }

    @Test
    @Config(fontScale = 2f)
    fun largeText() {
        fill()
        waitFor { isThere("Dentist") }
        picture("month-large")
        pressText("Week")
        picture("week-large")
        widget("widget-large", 200, 1)
        press("New event")
        waitFor { isThere("Name") }
        picture("event-large")
        rule.onNode(hasContentDescription("Repeat", substring = true)).performScrollTo().performClick()
        pressText("Every week")
        rule.onNode(hasContentDescription(name(today.dayOfWeek))).performScrollTo()
        picture("days-large")
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land-xhdpi")
    fun sideways() {
        fill()
        waitFor { isThere("Dentist") }
        picture("month-sideways")
    }

    @Test
    fun lightSettings() {
        fill()
        press("Menu")
        pressText("Settings")
        rule.waitForIdle()
        rule.onNodeWithText("Light theme").performClick()
        rule.waitForIdle()
        assertTrue(app.settings.light)
        picture("settings-light")
        press("Back")
        rule.waitForIdle()
        picture("month-light")
        pressText("Week")
        picture("week-light")
        rule.onNode(hasContentDescription("Dentist", substring = true)).performClick()
        waitFor { hasLabel("Edit") }
        picture("show-light")
    }
}
