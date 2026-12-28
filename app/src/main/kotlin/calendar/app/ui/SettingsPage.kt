package calendar.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import calendar.app.R
import calendar.app.data.Reminder
import calendar.app.data.Words
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

private const val REPOSITORY = "https://github.com/t0ma5/Calendar"

private enum class Open { WEEK_START, REMINDER, ALL_DAY_REMINDER, LICENCES }

@Composable
fun SettingsPage(hands: Hands, words: Words, onClose: () -> Unit) {
    val app = hands.app
    val settings = app.settings
    var open by rememberSaveable { mutableStateOf<Open?>(null) }
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val weekStarts = listOf(
        0L to stringResource(R.string.week_start_phone),
        DayOfWeek.MONDAY.value.toLong() to stringResource(R.string.monday),
        DayOfWeek.SATURDAY.value.toLong() to stringResource(R.string.saturday),
        DayOfWeek.SUNDAY.value.toLong() to stringResource(R.string.sunday),
    )

    ToolScreen(stringResource(R.string.settings), onClose) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.page().padding(bottom = 24.dp)) {
                Group(R.string.settings_look)
                Press(stringResource(R.string.week_start), weekStarts.firstOrNull { it.first == settings.weekStart }?.second.orEmpty()) { open = Open.WEEK_START }
                Setting(R.string.light_theme, null, settings.light) { settings.light = it }

                Group(R.string.reminders)
                Press(stringResource(R.string.new_reminder), words.reminder(settings.reminder, false)) { open = Open.REMINDER }
                Press(stringResource(R.string.new_all_day_reminder), words.reminder(settings.allDayReminder, true)) { open = Open.ALL_DAY_REMINDER }
                Press(stringResource(R.string.notifications), stringResource(R.string.notifications_note)) { hands.openNotificationSettings() }
                if (settings.reminder != Reminder.NEVER || settings.allDayReminder != Reminder.NEVER) RemindersOff(hands)

                Group(R.string.settings_backup)
                if (settings.backupFolder.isEmpty()) {
                    Press(stringResource(R.string.backup_on), stringResource(R.string.backup_on_note)) { hands.chooseBackupFolder() }
                } else {
                    Press(stringResource(R.string.backup_folder), app.backup.folderName()) { hands.chooseBackupFolder() }
                    Press(
                        stringResource(R.string.backup_now),
                        when {
                            settings.backupFailed -> stringResource(R.string.backup_failed)
                            settings.backupTime == 0L -> stringResource(R.string.backup_never)
                            else -> stringResource(R.string.backup_last, words.dayAndTime(Instant.ofEpochMilli(settings.backupTime).atZone(ZoneId.systemDefault()).toLocalDateTime()))
                        },
                    ) { backUp(app, always = true) }
                    Press(stringResource(R.string.backup_off), stringResource(R.string.backup_off_note)) { app.backup.turnOff() }
                }
                Press(stringResource(R.string.backup_file), stringResource(R.string.backup_file_note)) { hands.saveFile() }
                Press(stringResource(R.string.restore), stringResource(R.string.restore_note)) { hands.restore() }

                // The app can't look for a newer version by itself: it never goes online. The browser does.
                Group(R.string.about)
                Press(stringResource(R.string.licences), stringResource(R.string.licences_note)) { open = Open.LICENCES }
                Press(stringResource(R.string.updates), stringResource(R.string.updates_note, version)) { hands.browse("$REPOSITORY/releases/latest") }
                Press(stringResource(R.string.source), REPOSITORY.removePrefix("https://"), R.drawable.ic_github) { hands.browse(REPOSITORY) }
            }
        }
    }
    when (open) {
        null -> Unit
        Open.WEEK_START -> ChoiceBox(stringResource(R.string.week_start), weekStarts, settings.weekStart, { open = null }) {
            settings.weekStart = it
            open = null
        }
        Open.REMINDER -> ChoiceBox(stringResource(R.string.new_reminder), Reminder.entries.map { it to words.reminder(it, false) }, settings.reminder, { open = null }) {
            settings.reminder = it
            open = null
            if (it != Reminder.NEVER) hands.askForNotifications()
        }
        Open.ALL_DAY_REMINDER -> ChoiceBox(
            stringResource(R.string.new_all_day_reminder), Reminder.choices(true).map { it to words.reminder(it, true) }, settings.allDayReminder, { open = null },
        ) {
            settings.allDayReminder = it
            open = null
            if (it != Reminder.NEVER) hands.askForNotifications()
        }
        Open.LICENCES -> ActionBox(
            stringResource(R.string.licences), stringResource(R.string.licences_text), { open = null },
            listOf(Action(stringResource(R.string.close), strong = true) { open = null }),
        )
    }
}
