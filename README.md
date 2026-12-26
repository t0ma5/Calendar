# Calendar

Minimalist offline calendar for Android 11+ on phones with arm64. No internet permission, no Google Play services, no ads, no tracking.

**[Download](https://github.com/t0ma5/Calendar/releases)**, about 3 MB.

**State:** a test version. It passes its tests, but was never tried on a phone. Don't use it as your only calendar yet.

## How it looks

The real app with made-up events.

<table>
  <tr>
    <td align="center"><img src="docs/pictures/month.png" width="200" alt="Month"><br><sub>Month</sub></td>
    <td align="center"><img src="docs/pictures/week.png" width="200" alt="Week"><br><sub>Week</sub></td>
    <td align="center"><img src="docs/pictures/event.png" width="200" alt="An event"><br><sub>An event</sub></td>
    <td align="center"><img src="docs/pictures/light.png" width="200" alt="Light theme"><br><sub>Light theme</sub></td>
  </tr>
</table>

## What it does

- **Month** with the events of the chosen day, and **week** with its hours. Dark and light.
- **Repeats**: every day, week, month or year, for ever or until a date. Change or delete one day or all.
- **One reminder** for each event, also after a restart of the phone.
- **Calendars** such as Work and Family, each with a color. Hide the ones you don't need now.
- **Search** in names, places and notes.
- **Delete with undo** for 5 seconds.
- **Backup**: once a day by itself into a folder of your choice, or by hand. The file is an `.ics`, which other calendars can open. It is not encrypted.
- **Restore** adds events and never deletes any. It reads files of other calendars too.

## What it doesn't do

- Show events of Google, Outlook or other apps. The events are only in this app.
- Repeat every second week, on several days of the week, or on the last Friday of a month.
- Time zones: 14:00 stays 14:00 when you travel.

Removing the app deletes the events. Make a backup first.

The plan and the choices behind it are in [docs/PLAN.md](docs/PLAN.md).

## Licence

[AGPL-3.0](LICENSE). The font Montserrat has the [SIL Open Font License](docs/OFL.txt), the mark of GitHub is from Octicons, MIT.
