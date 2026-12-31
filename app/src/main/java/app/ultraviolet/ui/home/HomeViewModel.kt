package app.ultraviolet.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.background.screenScope
import app.ultraviolet.session.AccountCleanup
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The start screen's pages (the floating bar); each has one or more [HomeSection]s (the bar on top). */
enum class HomePage { Following, Browse, Moderation, Settings }

/** The start screen around the pages: which pages there are, the tab bar's place, the menu. (Tags: BrowseViewModel.) */
@HiltViewModel
class HomeViewModel @Inject constructor(
    session: SessionStore,
    private val gate: ModerationTabGate,
    private val cleanup: AccountCleanup,
    prefs: HomePrefs,
) : ViewModel(screenScope()) {
    val sessionState: StateFlow<SessionState> = session.state
    val navBarAtTop: StateFlow<Boolean> = prefs.navBarAtTop.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val navBarLabels: StateFlow<Boolean> = prefs.navBarLabels.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val swipeZones: StateFlow<SwipeZones> = prefs.swipeZones.stateIn(viewModelScope, SharingStarted.Eagerly, SwipeZones())

    private val _moderationTab = MutableStateFlow(false)
    /** Show the Mod tab (see [ModerationTabGate]). */
    val moderationTab: StateFlow<Boolean> = _moderationTab.asStateFlow()

    init {
        // Checked again when "any time" is switched in Settings.
        viewModelScope.launch { prefs.modTabAnyTime.collectLatest { _moderationTab.value = gate.visible(anyTime = it) } }
    }

    fun signOut() {
        cleanup.signOut()
    }
}
