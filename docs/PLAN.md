# Plan

Calendar (`calendar.app`) is a new, basic calendar for Android 11 and up, arm64. It has the look of Gallery and NoteSync.
English only, dark by default. No internet permission, no Google Play services, no ads, no tracking.

A step is done when its tests are green. Nothing is built, locally or on GitHub, before the owner says so.

**28 December 2026:** all steps are written, the tests are green on GitHub, and the app is out. The owner tried 0.1.11 on a phone,
with reminders and the widget, then 0.1.19 with names from before, "New event" on the icon and 30 minutes before, and it works. Still open: whether reminders come on time after many days in the background.

## Decided by the owner, 27 December 2026

- Events are in the app's own database, not in Android's calendar.
- Keep it basic. No time zones.
- Simple repeats (every day, week, month or year), one reminder for an event, and automatic backup. First left out, then
  brought back the same day.
- Two views: the month with the events of the chosen day, and the week.
- Calendars (Work, Family) are told apart by a small color square.
- Backup in the settings.
- 24-hour time everywhere, whatever the phone is set to.
- On 28 December added: several days of the week and every 2 weeks, a page that only shows an event, "Add to calendar" from other
  apps, "In 10 minutes" on a reminder, and a widget. After the first try on a phone also: a second reminder, a usual reminder for all-day
  events, links in the place and the note, copies of an event, and sharing one event. Then a reminder 30 minutes before, names from before,
  and "New event" on the icon of the app.
- The events in the week view stay smaller than the 48 dp of the design: seven days don't fit a phone otherwise.

Taken over from Contacts and Messages, not asked again: new code in Kotlin and Compose instead of a fork, the name of the package,
Android 11 and up, AGPL-3.0, tests on GitHub.

## What it can't do

- **Repeat in complicated ways.** No "every second day" or "last Friday of the month".
- **Remind you more than twice** of the same event, or ring until you answer. A reminder is one notification, which can be put off by 10 minutes.
- **Show events of Google, Outlook or other apps**, and they can't see the ones here.
- **Keep events after it is removed.** Removing the app deletes them, unless there is a backup.

## Steps

1. **Start**: project, look, GitHub workflow, database, month with the events of the day, add, edit, repeats, delete with undo.
2. **Reminders**: one for each event, also after a restart of the phone.
3. **Week and calendars**: the week view, calendars with name and color, search.
4. **Backup**: back up, restore and automatic backup in the settings, light theme.
5. **Release**: icon, README with pictures, first signed APK for others.
6. **More**: days of the week, a page to look at, events from other apps, reminders again in 10 minutes, a widget.
7. **Small helpers**: second reminder, links, copy, share.
8. **Less typing**: names from before, "New event" on the icon, 30 minutes before.

Whether reminders come on time can't be seen in tests, so new versions are tried on a real phone.

## Pages

| Page | What is there |
|---|---|
| Month | Title row with "December 2026", search, plus and menu. Tabs: Month, Week. The grid, at most three color squares under a day. Below it the events of the chosen day. Swipe for the next month, a tap on the title chooses a date |
| Week | Seven days, all-day events at the top, hours below, a line for now. Events have a thin border and their color square. On a narrow phone names are cut, a tap shows the event |
| Event | Only to look at: name, when, repeat, reminder, calendar, place, note. What is not set is left out. Edit and delete at the top, copy and share in the menu |
| Edit event | Name, all day, start, end, repeat (and until when), reminder, calendar, place, note. Name and time first. Below the name up to three names from before. What was typed stays if the app is closed |
| Calendars | Name and color, show or hide, add, rename, delete. Events of a hidden calendar still remind you |
| Search | In the place of the title row: name, place and note. What was found is bright, the words around it are quiet. If it is only in the note, that piece of the note is shown. Hidden calendars are left out |
| Widget | The day, a plus, and what comes next, as many as fit. A tap shows the event. Dark or light like the app |
| Settings | Week starts on, reminder for new events, notifications (opens Android's page), light theme, automatic backup, back up, restore, licences, check for updates (opens the browser), source |

Main menu: Today, Calendars, Settings. Plus opens a new event on the chosen day, at the next full hour, one hour long.
Today has a border in the text color, the chosen day the 2 dp line under it, so neither depends on color.

## How it works

**Time is what the clock says.** An event at 14:00 is saved as 14:00, without a zone. It stays at 14:00 when you travel or the clocks
change. An end before the start can't be saved. An event that ends at midnight isn't shown on the next day.

**Repeats** are every day, week, 2 weeks, month or year, for ever or until a date. By weeks it can be on several days, and the day it
begins on is always one of them. With "every 2 weeks" weeks begin on Monday, whatever the calendar shows. Files can have up to 99 weeks. The event is saved once, and the days are worked out when
they are shown. An event on the 31st comes on the last day of shorter months, one on 29 February on the 28th in other years. Editing or
deleting asks "Only this one" or "All". If the other days can't move along, for example into a week that is left out, there is only "Only this one". "Only this one" leaves out that day, and an edited one becomes an event of its own.

**Reminders** are none, at the start, or 10 minutes, 30 minutes, 1 hour or 1 day before. For all-day events: at 9:00 on the day or the day before.
An event can have two of them. If both were missed there is one notification, not two, and what is on today comes before tomorrow.
New events get the usual reminder from the settings. There is one for events with a time and one for all-day events.
If the time of a reminder is over already when the event is saved, nothing comes, and the app says so.
"In 10 minutes" in the notification puts it off, as often as you like, until the event is changed or over.
The app sets one exact alarm, for the next reminder only, and sets it again when that one has rung, an event changes, the phone restarts,
the clock or time zone changes, or the app is updated. A reminder missed while the phone was off comes when it is on again, if the event
isn't over. Android is asked for notifications when the first reminder is set. If the answer is no, the event is saved anyway and a notice says
that reminders are off. Some phones stop apps in the background to save battery: only longer use shows it.

**The database** is Android's own SQLite with three tables: `calendars`, `events` and `skipped` (days left out of a repeat). No Room: three
small tables don't need it, and the other apps don't have it either. One calendar, "My calendar", is there from the start and the last one can't be deleted.

The first version of the database, up to 0.1.6, had no days of the week. It is changed when the app starts, and the events stay.
The second one, up to 0.1.11, had only one reminder. After that an older version of the app can't be installed over the new one.

**The widget** is made of Android's own parts, without a library. It is drawn again when an event changes, when one is over and at midnight,
with an alarm that doesn't wake the phone. Its font is that of the phone: home screens don't load Montserrat.

**Events from other apps** ("Add to calendar") only fill in the page. Whatever is sent is checked, and what makes no sense is left out.

**Links** are found by the app itself, only web, email and phone. Everything else in a note stays text, as notes can come from others.
A phone number is only typed in, never called. The place is looked for on the map, unless it has a web address in it.

**Names from before** are shown from the second letter on, only for a new event that is typed here. They are the newest events of each name,
without those of hidden calendars. One of them fills in its name, its place if none is typed yet, and its calendar if none was chosen.
Taking another name changes them again. Time, note and reminder stay as they are. Nothing extra is saved for it.

**"New event" on the icon** is set by the app when it starts, not in a file of the app: Android opens those with an empty app, and what is
just being typed would be lost.

**A copy** is one event on another day and doesn't repeat. It asks for the day first.

**Sharing** writes one event into a file that only the chosen app may read. The name of the calendar and the reminders stay out of it, the
note does not. Of an event that repeats it can be one day or all. The files are deleted from the phone after a day, when the app starts.

**Deleting an event** happens at once, with "Undo" for 5 seconds. Deleting a calendar with events asks first and says how many go with it.

**Backup** is one `.ics` file, saved where you choose with Android's own file page, so no permission is needed. Other calendars can open
it. It keeps repeats, reminders and the calendar's name and color as well. It is not encrypted: "Everyone who has the file can read it."

**Automatic backup** writes the same file into a folder of your choice, once a day if something changed. It is taken over from Contacts:
Android's `JobScheduler`, the newest 10 files are kept, a new file is complete before an old one is removed, and a notice says so
if the folder is gone. It is off until a folder is chosen, and the settings show when the last one was made.

**Restore** adds events and never deletes any. The same file twice doesn't make them double. A day that was changed by itself takes its place in
the series that is here already. Files of other calendars work too, with
two limits the app tells afterwards, with numbers: an event that repeats in a way this app doesn't know comes in once, and of several
reminders only the first to ring is kept, moved to the nearest choice this app has, between two of them to the earlier one. Times with a zone are changed to the time on this phone.

**Google's cloud backup** of the app is switched off, so events don't leave the phone unasked. Moving to a new phone directly still
works from Android 12 on, if the maker of the phone supports it.

## Technology

- The versions of Contacts and Messages: Kotlin 2.5.0, AGP 9.5.3, Compose BOM 2026.12.00, `minSdk` 30, `targetSdk` 37, arm64-v8a, one
  module, no Hilt.
- Permissions: notifications, exact alarms (`USE_EXACT_ALARM`, on Android 12 `SCHEDULE_EXACT_ALARM`), start after a reboot. Only
  notifications are asked for. No access to calendar, contacts, files or the internet.
- `ui/` comes from the design skill, `data/` has one file each for the database, repeats, reminders, `.ics`, backup and settings.
- Tests with Robolectric, screenshots in dark and light, at normal and largest font, 360 dp wide. Must hold: an event survives backup and
  restore unchanged, days and repeats are right over New Year, on the 31st, on 29 February and when the clocks change, and the next
  reminder is set again after a restart.
- The workflow of Contacts: tests, lint, signed arm64 APK, and a check that the app asks for no internet. The key comes from the
  secrets of the repo and is never in it.

## Left for later, only if missed

- Birthdays from contacts, a year view.
