package app.ultraviolet.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.NotifyPrefs
import app.ultraviolet.notify.NotifyScope
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.ui.common.ChipChoices
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationRulesViewModel @Inject constructor(private val prefs: NotificationPrefs) : ViewModel() {
    val notify = prefs.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun setScope(scope: NotifyScope) = viewModelScope.launch { prefs.setScope(scope) }
    fun removeFavorite(id: String, login: String) = viewModelScope.launch { prefs.setFavorite(id, login, false) }
    fun setFavoritesBreakQuiet(on: Boolean) = viewModelScope.launch { prefs.setFavoritesBreakQuiet(on) }
    fun setCooldown(minutes: Int) = viewModelScope.launch { prefs.setCooldown(minutes) }
    // Not cancelled with the screen: the last text typed is still saved when Settings closes right after.
    fun setSkipCategories(text: String) = viewModelScope.launch(NonCancellable) { prefs.setSkipCategories(text) }
}

/**
 * Settings › Notifications, under the go-live timing: favorites only, favorite channels (own Android channel, may
 * break through quiet hours), categories that don't notify, the repeat cooldown (notify/GoLiveFilter.kt).
 */
internal fun LazyListScope.notificationRuleSettings(enabled: Boolean) {
    if (!enabled) return
    item(key = "notify-rules") { NotificationRulesSection() }
}

@Composable
private fun NotificationRulesSection(vm: NotificationRulesViewModel = hiltViewModel()) {
    val p = vm.notify.collectAsStateWithLifecycle().value ?: return
    val context = LocalContext.current
    Column {
        Heading(stringResource(R.string.notify_rules_title))
        Label(stringResource(R.string.notify_scope), stringResource(R.string.notify_scope_summary))
        ChipChoices(NotifyScope.entries, p.scope, vm::setScope) {
            stringResource(
                when (it) {
                    NotifyScope.All -> R.string.notify_scope_all
                    NotifyScope.Favorites -> R.string.notify_scope_favorites
                },
            )
        }
        Label(
            stringResource(R.string.notify_favorites),
            stringResource(if (p.favorites.isEmpty()) R.string.notify_favorites_none else R.string.notify_favorites_summary),
        )
        p.favorites.entries.sortedBy { it.value }.forEach { (id, login) ->
            ListedChannelRow(Icons.Default.Star, login, stringResource(R.string.notify_favorite_remove, login), MaterialTheme.colorScheme.primary) {
                vm.removeFavorite(id, login)
            }
        }
        OutlinedButton(onClick = { openFavoritesChannelSettings(context) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.notify_favorites_sound))
        }
        if (p.quietMode == QuietMode.NoNotifications) {
            SwitchRow(
                stringResource(R.string.notify_favorites_break_quiet),
                stringResource(R.string.notify_favorites_break_quiet_summary),
                p.favoritesBreakQuiet,
                vm::setFavoritesBreakQuiet,
            )
        }
        SkipCategoriesBox(p.skipCategories, vm::setSkipCategories)
        Label(stringResource(R.string.notify_cooldown), stringResource(R.string.notify_cooldown_summary))
        ChipChoices(NotifyPrefs.COOLDOWNS, p.cooldownMinutes, vm::setCooldown) { m ->
            if (m == 0) stringResource(R.string.notify_cooldown_off) else stringResource(R.string.nav_hours, m / 60)
        }
    }
}

/** Typed text is saved a moment after the last key, and when the screen goes away within that pause. */
@Composable
private fun SkipCategoriesBox(stored: String, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(stored) }
    val latest by rememberUpdatedState(text)
    val saved by rememberUpdatedState(stored)
    val save by rememberUpdatedState(onSave)
    DisposableEffect(Unit) { onDispose { if (latest != saved) save(latest) } }
    LaunchedEffect(text) {
        if (text == stored) return@LaunchedEffect
        delay(600)
        save(text)
    }
    OutlinedTextField(
        text, { text = it.take(2_000) },
        label = { Text(stringResource(R.string.notify_skip_categories)) },
        minLines = 2,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** Android's page for the favorites' notification type (made first, so it is there before the first one). */
private fun openFavoritesChannelSettings(context: Context) {
    LiveCheckWorker.ensureFavoritesChannel(context)
    val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, LiveCheckWorker.FAVORITES_CHANNEL_ID)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
