# Calendar

Minimalist offline calendar for Android 11+ on phones with arm64. No internet permission, no Google Play services, no ads, no tracking.

**[Download](https://github.com/t0ma5/Calendar/releases)**, about 3 MB.

**State:** a test version. It passes its tests and works on a real phone, but has not been in daily use for long. Don't use it as your only calendar yet.

## How it looks

The real app with made-up events.

<table>
  <tr>
    <td align="center"><img src="docs/pictures/month.png" width="200" alt="Month"><br><sub>Month</sub></td>
    <td align="center"><img src="docs/pictures/week.png" width="200" alt="Week"><br><sub>Week</sub></td>
    <td align="center"><img src="docs/pictures/event.png" width="200" alt="An event"><br><sub>An event</sub></td>
    <td align="center"><img src="docs/pictures/edit.png" width="200" alt="Changing it"><br><sub>Changing it</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/pictures/search.png" width="200" alt="Search"><br><sub>Search</sub></td>
    <td align="center"><img src="docs/pictures/light.png" width="200" alt="Light theme"><br><sub>Light theme</sub></td>
    <td align="center"><img src="docs/pictures/widget.png" width="200" alt="Widget"><br><sub>Widget</sub></td>
    <td align="center"><img src="docs/pictures/names.png" width="200" alt="Names from before"><br><sub>Names from before</sub></td>
  </tr>
</table>

## What it does

- **Month** with the events of the chosen day, and **week** with its hours. Dark and light.
- **Repeats**: every day, week, 2 weeks, month or year, for ever or until a date. By weeks also on several days, such as Monday and Thursday. Change or delete one day or all.
- **One or two reminders** for each event, such as 1 day and 30 minutes before, also after a restart of the phone. "In 10 minutes" in the notification brings it back later. New events can have a usual one, all-day events another.
- **Names from before**: type the first letters, and an event you had already fills in its name, place and calendar.
- **New event** also when you hold the icon of the app.
- **A page for each event** that only shows it, so nothing is changed by accident. Edit and delete are at the top.
- **Links**: a tap on a web address, an email address or a phone number in the note opens the right app, a tap on the place opens your map.
- **Copy** an event to another day, for what comes again but not regularly.
- **Share** one event as an `.ics` file, without the name of your calendar and without your reminders.
- **Widget** for the home screen with what comes next. Hidden calendars are left out.
- **Add to calendar** in other apps opens a new event here, already filled in. Nothing is saved before you say so.
- **Calendars** such as Work and Family, each with a color. Hide the ones you don't need now.
- **Search** in names, places and notes.
- **Delete with undo** for 5 seconds.
- **Backup**: once a day by itself into a folder of your choice, or by hand. The file is an `.ics`, which other calendars can open. It is not encrypted.
- **Restore** adds events and never deletes any. It reads files of other calendars too.

## What it doesn't do

- Show events of Google, Outlook or other apps. The events are only in this app.
- Repeat every second day or month, or on the last Friday of a month.
- Time zones: 14:00 stays 14:00 when you travel.

Removing the app deletes the events. Make a backup first.

The plan and the choices behind it are in [docs/PLAN.md](docs/PLAN.md).

## Licence

[AGPL-3.0](LICENSE). The font Montserrat has the [SIL Open Font License](docs/OFL.txt), the mark of GitHub is from Octicons, MIT.
