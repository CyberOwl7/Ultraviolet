package app.ultraviolet.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.ui.common.ReadingList
import app.ultraviolet.ui.common.ToTopEffect
import app.ultraviolet.ui.home.HomeSection
import app.ultraviolet.ui.onboarding.onboardingSettings
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.ui.common.CommunityNote
import app.ultraviolet.ui.common.UnofficialNotice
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
import app.ultraviolet.ui.common.BarTitle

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
    val restoreMutedSound by vm.restoreMutedSound.collectAsStateWithLifecycle()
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
    val setNotifications = rememberNotificationSwitch(vm::setGoLiveNotifications)
    val shoutsRow by hiltViewModel<ShoutsSettingsViewModel>().visible.collectAsStateWithLifecycle()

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
    // Read once something is typed: some four hundred texts.
    val searchTexts = remember(resources, shoutsRow) {
        val hidden = if (shoutsRow) emptySet() else setOf(R.string.shouts_setting)
        lazy { SettingsSearch.texts(hidden) { id -> runCatching { resources.getString(id) }.getOrDefault("") } }
    }
    // Back on the list, it is where it was left; from a search result, back leads to the results.
    val mainList = rememberLazyListState()
    var target by remember { mutableStateOf<SettingTarget?>(null) }
    BackHandler(enabled = page == null && search.isNotEmpty()) { search = "" }
    BackHandler(enabled = page != null) { page = null }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        // On the start screen, which already keeps clear of the status bar.
        contentWindowInsets = if (embedded) androidx.compose.foundation.layout.WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(page?.title ?: R.string.settings)) },
                navigationIcon = {
                    if (page != null || !embedded) {
                        IconButton(onClick = { if (page != null) page = null else onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        }
                    }
                },
                windowInsets = if (embedded) androidx.compose.foundation.layout.WindowInsets(0) else TopAppBarDefaults.windowInsets,
            )
        },
    ) { padding ->
        // A fresh list per page, so each opens at its top (or at the setting that was searched for).
        key(page) {
        val hits = remember(search, searchTexts) { if (search.isBlank()) emptyList() else SettingsSearch.find(search, searchTexts.value) }
        val changelog = if (page == SettingsPage.Changelog) changelogReleases() else null
        val list = if (page == null) mainList else rememberLazyListState()
        val wanted = target.takeIf { page != null }
        if (wanted != null) LaunchedEffect(wanted) { list.look(wanted) }
        if (embedded) ToTopEffect(HomeSection.Settings, list)
        CompositionLocalProvider(LocalSettingTarget provides wanted) {
        ReadingList(Modifier.padding(padding), list, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = bottomPadding)) {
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
                            shape = RoundedCornerShape(26.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                unfocusedBorderColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    if (search.isNotBlank()) {
                        if (hits.isEmpty()) item(key = "search-none") {
                            Text(stringResource(R.string.settings_search_none), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(hits, key = { "hit:" + it.first.name + ":" + it.second.title + ":" + it.second.summary }) { (p, text) ->
                            val name = text.title
                            val pageName = stringResource(p.title)
                            ListItem(
                                // The page it is on (unless it is the page itself), the setting's name and, where it has one, its summary.
                                overlineContent = if (pageName != name) ({ Text(pageName) }) else null,
                                headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = text.summary?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
                                leadingContent = { Icon(p.icon, null, tint = MaterialTheme.colorScheme.primary) },
                                modifier = Modifier.clickable(role = Role.Button) {
                                    target = SettingTarget(text.of ?: name).takeIf { pageName != name }
                                    page = p
                                },
                            )
                        }
                        return@ReadingList
                    }
                    item(key = "community") { CommunityNote() }
                    // First: several features (ad-free playback, redeeming, auto-claim, follows, presence) need it.
                    item(key = "account") {
                        SettingsCard(color = if (webLogin == null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                            app.ultraviolet.ui.accounts.AccountsRow()
                            WebLoginSection(webLogin, webLoginExpired, openWebLogin, onPaste = { pasteDialog = true }, onLogOut = vm::logOutWeb)
                            TvLoginSection() // optional: follows, claims and cheers without Twitch's integrity check
                        }
                    }
                    SettingsGroup.entries.forEach { group ->
                        item(key = "group:" + group.name) {
                            Heading(stringResource(group.title))
                        }
                        item(key = "pages:" + group.name) {
                            SettingsCard {
                                SettingsPage.entries.filter { it.group == group }.forEach { p -> SettingsPageRow(p) { target = null; page = p } }
                                if (group == SettingsGroup.Advanced) {
                                    TwitchCheckRow()
                                    DebugRow()
                                }
                            }
                        }
                    }
                    item(key = "unofficial") { UnofficialNotice(Modifier.padding(16.dp)) }
                    item(key = "version") { // version + build ID, as in the debug report (user rule: every build is told apart)
                        Text(
                            stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.BUILD_ID),
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SettingsPage.Playback -> {
                    item { QualitySettings() } // PlayerSettingsSection.kt
                    item {
                        Heading(stringResource(R.string.settings_heading_ads))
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
                    item {
                        ProxySection(
                            proxy = proxy,
                            onToggle = { on ->
                                if (on && !proxy.riskAccepted) riskDialog = true else vm.setProxyEnabled(on)
                            },
                            onSave = vm::setProxyTemplate,
                        )
                    }
                    playbackSettings(playback, vm) // delay behind live, then what goes on around the picture
                    item {
                        Heading(stringResource(R.string.settings_heading_past_videos))
                        SwitchRow(stringResource(R.string.restore_sound), stringResource(R.string.restore_sound_summary), restoreMutedSound) {
                            vm.setRestoreMutedSound(it)
                        }
                    }
                }
                SettingsPage.Player -> playerSettings()
                SettingsPage.Pip -> pipSettings(playback.miniPlayer, vm::setMiniPlayer) // mini player, PiP, back and leaving the app (PipSettingsSection.kt)
                SettingsPage.DataSaver -> dataSaverSettings() // mobile data / metered networks (DataSaverSection.kt)
                SettingsPage.Chat -> {
                    chatDisplaySettings()
                    chatFilterSettings() // highlights and filters (ChatFiltersSection.kt)
                    if (shoutsRow) shoutsSettings() // ShoutsSection.kt
                    emoteSettings(emoteProviders, vm::setEmoteProvider)
                    chatHistorySettings()
                }
                SettingsPage.WatchStreak -> watchStreakSettings(playback, vm, webLogin) // WatchStreakSection.kt
                SettingsPage.Notifications -> {
                    mentionAlertSettings() // mention alerts while away (MentionAlertsSection.kt)
                    item {
                        SwitchRow(stringResource(R.string.go_live_notifications), stringResource(R.string.go_live_summary), notifications, setNotifications)
                    }
                    if (notifications) {
                        notificationTimerSettings() // interval, quiet hours, muted channels (NavLoginSettings.kt)
                        notificationRuleSettings() // favorites, skipped categories, cooldown (NotificationRulesSection.kt)
                        streamAlertSettings() // category and title alerts (StreamAlertsSection.kt)
                    }
                }
                SettingsPage.LiveEvents -> liveEventsSettings() // raids and the bars over the chat (LiveEventsSection.kt)
                SettingsPage.Support -> {
                    item {
                        Heading(stringResource(R.string.support_mode))
                        Hint(stringResource(R.string.support_mode_summary))
                        if (supported.isEmpty()) Hint(stringResource(R.string.support_mode_empty))
                    }
                    items(supported.entries.sortedBy { it.value }, key = { it.key }) { (id, login) ->
                        ListedChannelRow(Icons.Default.Favorite, login, stringResource(R.string.remove_support, login), MaterialTheme.colorScheme.primary) {
                            vm.removeSupported(id, login)
                        }
                    }
                    presenceSettings() // Twitch presence companion (PresenceSettingsSection.kt)
                }
                SettingsPage.CreatorSupport -> creatorSupportSettings() // CreatorSupportSection.kt
                SettingsPage.Updates -> updatesSettings() // UpdatesSection.kt
                SettingsPage.Changelog -> changelogSettings(changelog) // ChangelogSection.kt
                SettingsPage.Appearance -> {
                    appearanceSettings() // colour themes (AppearanceSection.kt)
                    languageSettings() // the app's language (LanguageSection.kt)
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
}

@Composable
private fun WebLoginSection(login: String?, expired: Boolean, onLogIn: () -> Unit, onPaste: () -> Unit, onLogOut: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (login != null) {
        // Done: one line says so, with the way out beside it.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingText(stringResource(R.string.web_login_section), stringResource(R.string.web_login_as, login), Modifier.weight(1f))
            TextButton(onClick = onLogOut) { Text(stringResource(R.string.log_out)) }
        }
        if (expired) {
            // LoginRefusal.Expired from the last stream: playback, points and redeems run without it now.
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.web_login_expired), style = MaterialTheme.typography.bodySmall, color = colors.error)
                Button(onClick = onLogIn) { Text(stringResource(R.string.web_login_again)) }
            }
        }
        return
    }
    Column(Modifier.padding(16.dp)) {
        Text(stringResource(R.string.web_login_section), style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
        Spacer(Modifier.height(4.dp))
        var advanced by rememberSaveable { mutableStateOf(false) }
        Text(
            stringResource(R.string.web_login_features) + (if (advanced) "\n\n" + stringResource(R.string.web_login_summary) else ""),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onPrimaryContainer,
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onLogIn) { Text(stringResource(R.string.web_login_button)) }
            // Pasting a token is the fallback for when the login page doesn't work in the app.
            if (advanced) OutlinedButton(onClick = onPaste) { Text(stringResource(R.string.web_login_paste)) }
            else TextButton(onClick = { advanced = true }) { Text(stringResource(R.string.nav_advanced)) }
        }
    }
}

@Composable
private fun ProxySection(proxy: SettingsStore.Proxy, onToggle: (Boolean) -> Unit, onSave: (String) -> Unit) {
    var text by remember(proxy.template) { mutableStateOf(proxy.template) }
    val valid = PlaybackResolver.isValidProxyTemplate(text)
    SwitchRow(stringResource(R.string.proxy_section), stringResource(R.string.proxy_summary), proxy.enabled && proxy.riskAccepted, onToggle)
    if (proxy.enabled && proxy.riskAccepted) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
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
