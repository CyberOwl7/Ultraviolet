package app.ultraviolet.emotes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.BackgroundDownloads
import app.ultraviolet.background.screenScope
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.ui.settings.Heading
import app.ultraviolet.ui.settings.Hint
import app.ultraviolet.ui.settings.PickRow
import app.ultraviolet.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private val providers = listOf(
    EmoteProvider.SevenTv to R.string.emotes_7tv,
    EmoteProvider.Bttv to R.string.emotes_bttv,
    EmoteProvider.Ffz to R.string.emotes_ffz,
)

/**
 * The "Third-party emotes" switches for the settings list. Lives here so the shared SettingsScreen only needs a
 * one-line call.
 */
fun LazyListScope.emoteSettings(enabled: Set<EmoteProvider>, onChange: (EmoteProvider, Boolean) -> Unit) {
    item(key = "emotes-header") {
        Heading(stringResource(R.string.emotes_section))
        Hint(stringResource(R.string.emotes_section_summary))
    }
    providers.forEach { (provider, label) ->
        item(key = "emotes-${provider.name}") {
            SwitchRow(stringResource(label), null, provider in enabled) { onChange(provider, it) }
        }
    }
    item(key = "emotes-downloads") { EmoteDownloadSettings() }
}

@HiltViewModel
class EmoteSettingsViewModel @Inject constructor(
    private val prefs: EmotePrefs,
    private val background: BackgroundDownloads,
    scheduler: EmoteCacheScheduler,
) : ViewModel(screenScope()) {
    val precache = prefs.precache.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val wifiOnly = background.wifiOnly.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val gifPreviews = prefs.gifPreviews.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val chatGifs = prefs.chatGifs.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val recentCount = prefs.recentCount.stateIn(viewModelScope, SharingStarted.Eagerly, EmotePrefs.DEFAULT_RECENT)
    val plainWords = prefs.suggestPlainWords.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val avatars = prefs.suggestAvatars.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    init {
        scheduler.ensureStarted() // applies changes here to the background job
    }

    fun setPrecache(on: Boolean) = viewModelScope.launch { prefs.setPrecache(on) }
    fun setWifiOnly(on: Boolean) = viewModelScope.launch { background.setWifiOnly(on) }
    fun setGifPreviews(on: Boolean) = viewModelScope.launch { prefs.setGifPreviews(on) }
    fun setChatGifs(on: Boolean) = viewModelScope.launch { prefs.setChatGifs(on) }
    fun setRecentCount(n: Int) = viewModelScope.launch { prefs.setRecentCount(n) }
    fun setPlainWords(on: Boolean) = viewModelScope.launch { prefs.setSuggestPlainWords(on) }
    fun setAvatars(on: Boolean) = viewModelScope.launch { prefs.setSuggestAvatars(on) }
}

/** Pre-loading emotes in the background, the Wi-Fi rule for all background downloads, GIFs in chat. */
@Composable
private fun EmoteDownloadSettings(vm: EmoteSettingsViewModel = hiltViewModel()) {
    val precache by vm.precache.collectAsStateWithLifecycle()
    val wifiOnly by vm.wifiOnly.collectAsStateWithLifecycle()
    val gifPreviews by vm.gifPreviews.collectAsStateWithLifecycle()
    val chatGifs by vm.chatGifs.collectAsStateWithLifecycle()
    val recentCount by vm.recentCount.collectAsStateWithLifecycle()
    val plainWords by vm.plainWords.collectAsStateWithLifecycle()
    val avatars by vm.avatars.collectAsStateWithLifecycle()
    Column {
        PickRow(
            stringResource(R.string.emotes_recent_count), stringResource(R.string.emotes_recent_count_summary), recentCount,
            (EmotePrefs.RECENT_CHOICES + recentCount).distinct().sorted().map { it to it.toString() },
        ) { vm.setRecentCount(it) }
        SwitchRow(stringResource(R.string.suggest_plain_words), stringResource(R.string.suggest_plain_words_summary), plainWords) { vm.setPlainWords(it) }
        SwitchRow(stringResource(R.string.suggest_avatars), stringResource(R.string.suggest_avatars_summary), avatars) { vm.setAvatars(it) }
        SwitchRow(stringResource(R.string.emotes_precache), stringResource(R.string.emotes_precache_summary), precache) { vm.setPrecache(it) }
        SwitchRow(stringResource(R.string.background_wifi_only), stringResource(R.string.background_wifi_only_summary), wifiOnly) { vm.setWifiOnly(it) }
        SwitchRow(stringResource(R.string.emotes_chat_gifs), stringResource(R.string.emotes_chat_gifs_summary), chatGifs) { vm.setChatGifs(it) }
        SwitchRow(stringResource(R.string.emotes_gif_previews), stringResource(R.string.emotes_gif_previews_summary), gifPreviews) { vm.setGifPreviews(it) }
    }
}
