package app.ultraviolet.ui.settings

import app.ultraviolet.background.screenScope
import app.ultraviolet.settings.FoldStart
import app.ultraviolet.settings.PanelFolds
import kotlinx.coroutines.flow.map
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.notify.LiveCheckWorker
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val webLogin: WebLoginStore,
    private val playbackSettings: PlaybackSettings,
    private val notificationPrefs: NotificationPrefs,
    private val folds: PanelFolds,
    @ApplicationContext private val context: Context,
) : ViewModel(screenScope()) {
    val webLoginName: StateFlow<String?> = webLogin.login
    /** Twitch called the twitch.tv login expired the last time a stream was asked for with it. */
    val webLoginExpired: StateFlow<Boolean> = app.ultraviolet.session.WebLoginHealth.expired
    val proxy = settings.proxy.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.Proxy(false, "", false))

    private val _message = MutableStateFlow<String?>(null)
    /** A one-line result to show (token saved / rejected). */
    val message: StateFlow<String?> = _message.asStateFlow()
    fun messageShown() { _message.value = null }

    fun saveWebToken(raw: String) = viewModelScope.launch {
        _message.value = webLogin.save(raw).fold({ context.getString(R.string.web_token_saved, it) }, { it.message ?: context.getString(R.string.web_token_failed) })
    }

    fun logOutWeb() = viewModelScope.launch {
        webLogin.clear()
        WebLoginCleanup.clearWebView()
        _message.value = context.getString(R.string.web_login_removed)
    }

    fun setProxyEnabled(on: Boolean, riskAccepted: Boolean = false) =
        viewModelScope.launch { settings.setProxyEnabled(on, riskAccepted) }

    fun setProxyTemplate(template: String) = viewModelScope.launch { settings.setProxyTemplate(template) }

    val playback = playbackSettings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPrefs())
    fun setLowLatency(on: Boolean) = viewModelScope.launch { playbackSettings.setLowLatency(on) }
    fun setCatchUpSpeed(speed: Float) = viewModelScope.launch { playbackSettings.setCatchUpSpeed(speed) }
    fun setFocus(on: Boolean) = viewModelScope.launch { playbackSettings.setFocus(on) }
    /** How the stream info and stats are when a channel opens. */
    val infoStart = folds.stored.map { it?.info ?: FoldStart.AsLeft }.stateIn(viewModelScope, SharingStarted.Eagerly, FoldStart.AsLeft)
    fun setInfoStart(start: FoldStart) = viewModelScope.launch { folds.setInfo(start) }
    fun setShowStats(on: Boolean) = viewModelScope.launch { playbackSettings.setShowStats(on) }
    fun setMiniPlayer(on: Boolean) = viewModelScope.launch { playbackSettings.setMiniPlayer(on) }
    fun setPauseForOtherAudio(on: Boolean) = viewModelScope.launch { playbackSettings.setPauseForOtherAudio(on) }
    fun setLurkCollapses(on: Boolean) = viewModelScope.launch { playbackSettings.setLurkCollapses(on) }
    fun setExperimentalToken(on: Boolean) = viewModelScope.launch { playbackSettings.setExperimentalToken(on) }
    fun setExperimentalAv1(on: Boolean) = viewModelScope.launch { playbackSettings.setExperimentalAv1(on) }
    fun setAutoIntegrity(on: Boolean) = viewModelScope.launch { playbackSettings.setAutoIntegrity(on) }
    fun setReportMinutesWatched(on: Boolean) = viewModelScope.launch { playbackSettings.setReportMinutesWatched(on) }
    fun setTokenProxyEnabled(on: Boolean) = viewModelScope.launch { playbackSettings.setTokenProxyEnabled(on) }
    fun setTokenProxy(host: String, port: Int?, user: String, password: String) =
        viewModelScope.launch { playbackSettings.setTokenProxy(host, port, user, password) }

    val blockAds = settings.blockAds.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val keepPlaying = settings.keepPlayingDuringAds.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val restoreMutedSound = settings.restoreMutedSound.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val supported = settings.supportedChannels.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val goLiveNotifications = settings.goLiveNotifications.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val emoteProviders = settings.emoteProviders.stateIn(
        viewModelScope, SharingStarted.Eagerly, EmoteProvider.entries.toSet() - EmoteProvider.Twitch,
    )

    fun setEmoteProvider(provider: EmoteProvider, on: Boolean) = viewModelScope.launch { settings.setEmoteProvider(provider, on) }

    fun setBlockAds(on: Boolean) = viewModelScope.launch { settings.setBlockAds(on) }

    fun setKeepPlaying(on: Boolean) = viewModelScope.launch { settings.setKeepPlayingDuringAds(on) }

    fun setRestoreMutedSound(on: Boolean) = viewModelScope.launch { settings.setRestoreMutedSound(on) }

    fun removeSupported(channelId: String, login: String) =
        viewModelScope.launch { settings.setSupported(channelId, login, false) }

    fun setGoLiveNotifications(on: Boolean) = viewModelScope.launch {
        settings.setGoLiveNotifications(on)
        LiveCheckWorker.schedule(context, on, notificationPrefs.current().intervalMinutes)
    }
}
