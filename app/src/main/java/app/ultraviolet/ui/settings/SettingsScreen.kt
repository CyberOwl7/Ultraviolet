package app.ultraviolet.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.ui.onboarding.onboardingSettings
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.ui.common.CommunityNote
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import app.ultraviolet.emotes.emoteSettings
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChoiceMenuItem
import app.ultraviolet.ui.common.MenuValue

@Composable
private fun RiskDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.proxy_risk_title)) },
        text = { Text(stringResource(R.string.proxy_risk_text), modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.proxy_risk_accept), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PasteTokenDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val token = rememberTextFieldState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_login_paste)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.web_login_paste_help), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedSecureTextField(
                    state = token,
                    label = { Text("auth-token") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(token.text.toString()) }, enabled = token.text.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    openWebLogin: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
    /** A page of the start screen (its last tab): a small title bar, back only inside a page, room for the tab bar. */
    embedded: Boolean = false,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val blockAds by vm.blockAds.collectAsStateWithLifecycle()
    val supported by vm.supported.collectAsStateWithLifecycle()
    val keepPlaying by vm.keepPlaying.collectAsStateWithLifecycle()
    val webLogin by vm.webLoginName.collectAsStateWithLifecycle()
    val webLoginExpired by vm.webLoginExpired.collectAsStateWithLifecycle()
    val proxy by vm.proxy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var pasteDialog by remember { mutableStateOf(false) }
    var riskDialog by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }
    val notifications by vm.goLiveNotifications.collectAsStateWithLifecycle()
    val emoteProviders by vm.emoteProviders.collectAsStateWithLifecycle()
    val playback by vm.playback.collectAsStateWithLifecycle()
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.setGoLiveNotifications(granted)
    }

    if (riskDialog) {
        RiskDialog(
            onAccept = { riskDialog = false; vm.setProxyEnabled(true, riskAccepted = true) },
            onDismiss = { riskDialog = false },
        )
    }
    if (pasteDialog) {
        PasteTokenDialog(onSave = { pasteDialog = false; vm.saveWebToken(it) }, onDismiss = { pasteDialog = false })
    }
    // The main list shows the account card and one row per page; a page shows its settings. Back returns to the list.
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // The search on the main list: what every page shows, in the app's language (SettingsSearchIndex).
    var search by rememberSaveable { mutableStateOf("") }
    val resources = androidx.compose.ui.platform.LocalResources.current
    val searchTexts = remember(resources) { SettingsSearch.texts { id -> runCatching { resources.getString(id) }.getOrDefault("") } }
    BackHandler(enabled = page != null) { page = null }
    // A large title that folds into the bar as the list scrolls.
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = if (embedded) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        // On the start screen, which already keeps clear of the status bar.
        contentWindowInsets = if (embedded) androidx.compose.foundation.layout.WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (embedded) {
                TopAppBar(
                    title = { Text(stringResource(page?.title ?: R.string.settings)) },
                    navigationIcon = {
                        if (page != null) {
                            IconButton(onClick = { page = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                        }
                    },
                    windowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                )
            } else {
                LargeTopAppBar(
                    scrollBehavior = scrollBehavior,
                    title = { Text(stringResource(page?.title ?: R.string.settings)) },
                    navigationIcon = {
                        IconButton(onClick = { if (page != null) page = null else onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        }
                    },
                )
            }
        },
    ) { padding ->
        // A fresh list per page, so each opens at its top.
        key(page) {
        LazyColumn(Modifier.padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = bottomPadding)) {
            when (page) {
                null -> {
                    item(key = "search") {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            placeholder = { Text(stringResource(R.string.settings_search)) },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Default.Close, stringResource(R.string.nav_clear)) }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    if (search.isNotBlank()) {
                        val hits = SettingsSearch.find(search, searchTexts)
                        if (hits.isEmpty()) item(key = "search-none") {
                            Text(stringResource(R.string.settings_search_none), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(hits, key = { "hit:" + it.first.name + ":" + it.second }) { (p, text) ->
                            ListItem(
                                headlineContent = { Text(text, maxLines = 2) },
                                supportingContent = { Text(stringResource(p.title)) },
                                leadingContent = { Icon(p.icon, null, tint = MaterialTheme.colorScheme.primary) },
                                modifier = Modifier.clickable { page = p; search = "" },
                            )
                        }
                        return@LazyColumn
                    }
                    item { CommunityNote() }
                    // First: several features (ad-free playback, redeeming, auto-claim, follows, presence) need it.
                    item { WebLoginSection(webLogin, webLoginExpired, openWebLogin, onPaste = { pasteDialog = true }, onLogOut = vm::logOutWeb) }
                    item { TvLoginSection() } // optional: follows, claims and cheers without Twitch's integrity check
                    SettingsGroup.entries.forEach { group ->
                        item(key = "group:" + group.name) {
                            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) { SectionTitle(stringResource(group.title)) }
                        }
                        items(SettingsPage.entries.filter { it.group == group }, key = { it.name }) { p -> SettingsPageRow(p) { page = p } }
                    }
                    debugSettings()
                    item(key = "version") { // version + build ID, as in the debug report (user rule: every build is told apart)
                        Text(
                            stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.BUILD_ID),
                            Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsPage.Playback -> {
                    playbackSettings(playback, vm)
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    streamTokenSettings(playback, vm, webLogin) // ExperimentalSection.kt
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    item {
                        SwitchRow(stringResource(R.string.block_ads), stringResource(R.string.block_ads_summary), blockAds) {
                            vm.setBlockAds(it)
                        }
                    }
                    if (blockAds) {
                        item {
                            SwitchRow(stringResource(R.string.keep_playing), stringResource(R.string.keep_playing_summary), keepPlaying) {
                                vm.setKeepPlaying(it)
                            }
                        }
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    item {
                        ProxySection(
                            proxy = proxy,
                            onToggle = { on ->
                                if (on && !proxy.riskAccepted) riskDialog = true else vm.setProxyEnabled(on)
                            },
                            onSave = vm::setProxyTemplate,
                        )
                    }
                }
                SettingsPage.Player -> playerSettings()
                SettingsPage.Pip -> pipSettings() // PiP, back and leaving the app (PipSettingsSection.kt)
                SettingsPage.DataSaver -> dataSaverSettings() // mobile data / metered networks (DataSaverSection.kt)
                SettingsPage.Chat -> {
                    chatDisplaySettings()
                    chatFilterSettings() // highlights and filters (ChatFiltersSection.kt)
                    mentionAlertSettings() // mention alerts while away (MentionAlertsSection.kt)
                    emoteSettings(emoteProviders, vm::setEmoteProvider)
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    chatHistorySettings()
                }
                SettingsPage.WatchStreak -> watchStreakSettings(playback, vm, webLogin) // WatchStreakSection.kt
                SettingsPage.Notifications -> {
                    item {
                        SwitchRow(stringResource(R.string.go_live_notifications), stringResource(R.string.go_live_summary), notifications) { on ->
                            if (on && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else vm.setGoLiveNotifications(on)
                        }
                    }
                    notificationTimerSettings(notifications) // interval, quiet hours, muted channels (NavLoginSettings.kt)
                    notificationRuleSettings(notifications) // favorites, skipped categories, cooldown (NotificationRulesSection.kt)
                    streamAlertSettings(notifications) // category and title alerts (StreamAlertsSection.kt)
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    liveEventsSettings()
                }
                SettingsPage.Support -> {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(stringResource(R.string.support_mode), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text(stringResource(R.string.support_mode_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (supported.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.support_mode_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    items(supported.entries.sortedBy { it.value }, key = { it.key }) { (id, login) ->
                        ListItem(
                            leadingContent = { Icon(Icons.Default.Favorite, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                IconButton(onClick = { vm.removeSupported(id, login) }) {
                                    Icon(Icons.Default.Close, stringResource(R.string.remove_support, login))
                                }
                            },
                        ) { Text(login) }
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    presenceSettings() // Twitch presence companion (PresenceSettingsSection.kt)
                }
                SettingsPage.CreatorSupport -> creatorSupportSettings() // CreatorSupportSection.kt
                SettingsPage.Updates -> updatesSettings() // UpdatesSection.kt
                SettingsPage.Appearance -> {
                    appearanceSettings() // colour themes (AppearanceSection.kt)
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    dateTimeSettings() // date and time formats (DateTimeSection.kt)
                    startScreenSettings()
                    onboardingSettings() // tips, intro again (ui/onboarding)
                }
                SettingsPage.Backup -> backupSettings() // BackupSection.kt
                SettingsPage.Scripts -> scriptsSettings() // scriptlet rules for Twitch's pages (ScriptsSection.kt)
                SettingsPage.Experimental -> experimentalSettings(playback, vm, webLogin) // ExperimentalSection.kt
            }
        }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun WebLoginSection(login: String?, expired: Boolean, onLogIn: () -> Unit, onPaste: () -> Unit, onLogOut: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = if (login == null) colors.primaryContainer else colors.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(R.string.web_login_section),
                style = MaterialTheme.typography.titleMedium,
                color = if (login == null) colors.onPrimaryContainer else colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            if (login != null) {
                Text(stringResource(R.string.web_login_as, login), style = MaterialTheme.typography.bodyMedium)
                if (expired) {
                    // LoginRefusal.Expired from the last stream: playback, points and redeems run without it now.
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.web_login_expired), style = MaterialTheme.typography.bodySmall, color = colors.error)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onLogIn) { Text(stringResource(R.string.web_login_again)) }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onLogOut, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.web_login_log_out)) }
            } else {
                Text(
                    stringResource(R.string.web_login_features) + "\n\n" + stringResource(R.string.web_login_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer,
                )
                Spacer(Modifier.height(12.dp))
                var advanced by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onLogIn) { Text(stringResource(R.string.web_login_button)) }
                    Spacer(Modifier.width(8.dp))
                    // Pasting a token is the fallback for when the login page doesn't work in the app.
                    if (advanced) OutlinedButton(onClick = onPaste) { Text(stringResource(R.string.web_login_paste)) }
                    else TextButton(onClick = { advanced = true }) { Text(stringResource(R.string.nav_advanced)) }
                }
            }
        }
    }
}

@Composable
private fun ProxySection(proxy: SettingsStore.Proxy, onToggle: (Boolean) -> Unit, onSave: (String) -> Unit) {
    var text by remember(proxy.template) { mutableStateOf(proxy.template) }
    val valid = PlaybackResolver.isValidProxyTemplate(text)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle(stringResource(R.string.proxy_section))
                Text(stringResource(R.string.proxy_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = proxy.enabled && proxy.riskAccepted, onCheckedChange = onToggle)
        }
        if (proxy.enabled && proxy.riskAccepted) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.proxy_url)) },
                placeholder = { Text("https://proxy.example/live/\$channel") },
                isError = text.isNotBlank() && !valid,
                supportingText = { Text(stringResource(if (text.isBlank() || valid) R.string.proxy_url_help else R.string.proxy_url_invalid)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onSave(text) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                TextButton(onClick = { onSave(text) }, enabled = valid && text.trim() != proxy.template) { Text(stringResource(R.string.save)) }
                if (proxy.template.isBlank()) {
                    Text(stringResource(R.string.proxy_not_set), style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A setting with a list of choices: its name and summary, the current choice; tap for the list. */
@Composable
internal fun <T> PickRow(title: String, summary: String?, current: T, options: List<Pair<T, String>>, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            MenuValue(options.firstOrNull { it.first == current }?.second.orEmpty(), open)
        }
        AppDropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            options.forEach { (value, label) ->
                ChoiceMenuItem(label, value == current, onClick = { open = false; onChoose(value) })
            }
        }
    }
}
