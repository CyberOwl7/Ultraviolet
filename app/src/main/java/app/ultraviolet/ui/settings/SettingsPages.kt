package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R

/** The pages Settings is split into, in the order the main list shows them. */
enum class SettingsPage(val icon: ImageVector, @StringRes val title: Int, @StringRes val summary: Int) {
    Playback(Icons.Default.PlayCircle, R.string.settings_page_playback, R.string.settings_page_playback_summary),
    Player(Icons.Default.TouchApp, R.string.settings_page_player, R.string.settings_page_player_summary),
    Pip(Icons.Default.PictureInPictureAlt, R.string.settings_page_pip, R.string.settings_page_pip_summary),
    DataSaver(Icons.Default.DataSaverOn, R.string.settings_page_data_saver, R.string.settings_page_data_saver_summary),
    Chat(Icons.AutoMirrored.Filled.Chat, R.string.settings_page_chat, R.string.settings_page_chat_summary),
    WatchStreak(Icons.Default.LocalFireDepartment, R.string.settings_page_watch_streak, R.string.settings_page_watch_streak_summary),
    Notifications(Icons.Default.Notifications, R.string.settings_page_notifications, R.string.settings_page_notifications_summary),
    Support(Icons.Default.Favorite, R.string.settings_page_support, R.string.settings_page_support_summary),
    CreatorSupport(Icons.Default.VolunteerActivism, R.string.settings_page_creator, R.string.settings_page_creator_summary),
    Appearance(Icons.Default.Palette, R.string.settings_page_appearance, R.string.settings_page_appearance_summary),
    Scripts(Icons.Default.Code, R.string.settings_page_scripts, R.string.settings_page_scripts_summary),
    Updates(Icons.Default.SystemUpdate, R.string.settings_page_updates, R.string.settings_page_updates_summary),
    Backup(Icons.Default.SettingsBackupRestore, R.string.settings_page_backup, R.string.settings_page_backup_summary),
    Experimental(Icons.Default.Science, R.string.settings_page_experimental, R.string.settings_page_experimental_summary),
}

/** A row on the main Settings list that opens [page]. */
@Composable
internal fun SettingsPageRow(page: SettingsPage, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(page.icon, null, Modifier.padding(end = 16.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(stringResource(page.title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(page.summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}
