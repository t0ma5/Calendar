package calendar.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import calendar.app.data.Event
import calendar.app.data.EventCalendar
import calendar.app.data.Reminder
import calendar.app.data.Repeat
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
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
        return rule.runOnUiThread<Bitmap> {
            // The window in front, for example a menu
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 }
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image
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
                add(mine, "Choir", monday.minusWeeks(4).plusDays(2), 15, 17, Repeat.WEEK, "Music school")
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
        pressText("Coffee")
        waitFor { isThere("Name") }
        picture("readme-event")
        press("Back")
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
        pressText("Every week")
        press("Save")
        waitFor { app.store.events.size == 1 }
        val event = app.store.events.single()
        assertEquals(today.atTime(8, 15), event.start)
        assertEquals(today.atTime(9, 15), event.end)
        assertEquals(Repeat.WEEK, event.repeat)
        assertEquals(Reminder.NEVER, event.reminder)
        waitFor { isThere("Choir") }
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
        waitFor { isThere("Name") }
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
        waitFor { isThere("Name") }
        rule.onNode(hasText("Meeting") and hasSetTextAction()).performTextInput("!")
        press("Save")
        rule.onNodeWithText("This event repeats").assertExists()
        picture("which")
        pressText("Only this one")
        waitFor { app.store.events.size == 4 }
        assertEquals(setOf(today), app.store.events.single { it.repeat == Repeat.WEEK }.skipped)
        assertEquals("Meeting", app.store.events.single { it.repeat == Repeat.WEEK }.name)
    }

    @Test
    fun week() {
        fill()
        pressText("Week")
        rule.waitForIdle()
        picture("week")
        rule.onNode(hasContentDescription("Dentist", substring = true)).performClick()
        waitFor { isThere("Name") }
        rule.onNode(hasText("Dentist") and hasSetTextAction()).assertExists()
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
        press("New event")
        waitFor { isThere("Name") }
        picture("event-large")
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
    }
}
