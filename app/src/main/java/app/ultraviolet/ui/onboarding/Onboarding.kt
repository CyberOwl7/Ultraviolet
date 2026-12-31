package app.ultraviolet.ui.onboarding

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.onboarding.OnboardingPrefs
import app.ultraviolet.onboarding.Tips
import app.ultraviolet.ui.settings.LinkRow
import app.ultraviolet.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The intro's state for the whole app: whether it shows (the update dialog waits for it) and asks to show it again. */
object Intro {
    /** Showing now (read by MainActivity so the update dialog doesn't open on top). */
    val showing = MutableStateFlow(false)

    /** Settings › Start screen › Show the intro again. */
    val requested = MutableStateFlow(false)
}

/** One page of the intro. */
private class IntroPage(val icon: ImageVector, @StringRes val title: Int, @StringRes val text: Int)

private val PAGES = listOf(
    IntroPage(Icons.Default.AutoAwesome, R.string.intro_welcome_title, R.string.intro_welcome_text),
    IntroPage(Icons.Default.Home, R.string.intro_home_title, R.string.intro_home_text),
    IntroPage(Icons.Default.PlayCircle, R.string.intro_watch_title, R.string.intro_watch_text),
    IntroPage(Icons.AutoMirrored.Filled.Chat, R.string.intro_chat_title, R.string.intro_chat_text),
    IntroPage(Icons.Default.NotificationsActive, R.string.intro_more_title, R.string.intro_more_text),
)

/** A tip; [needsLogin]: about something guests don't have. */
private class Tip(@StringRes val text: Int, val needsLogin: Boolean = false)

/** The tips, in the order they come round. New ones go at the end (the saved counter keeps its place). */
private val TIPS = listOf(
    Tip(R.string.tip_mini_player),
    Tip(R.string.tip_menu),
    Tip(R.string.tip_multi_view),
    Tip(R.string.tip_pinch),
    Tip(R.string.tip_tags),
    Tip(R.string.tip_gestures),
    Tip(R.string.tip_reply),
    Tip(R.string.tip_emote_suggestions),
    Tip(R.string.tip_fold_info),
    Tip(R.string.tip_support_mode),
    Tip(R.string.tip_mute_bell),
    Tip(R.string.tip_settings_search),
    Tip(R.string.tip_swipe_zones),
    Tip(R.string.tip_auto_lurk, needsLogin = true),
    Tip(R.string.tip_quick_tile, needsLogin = true),
    Tip(R.string.tip_own_channel, needsLogin = true),
    Tip(R.string.tip_backup),
    Tip(R.string.tip_refresh),
    Tip(R.string.tip_earlier_chat),
    Tip(R.string.tip_floating_buttons, needsLogin = true),
    Tip(R.string.tip_stats),
    Tip(R.string.tip_chat_text_size),
    Tip(R.string.tip_mini_player_away),
    Tip(R.string.tip_swipe_banners),
    Tip(R.string.tip_chat_swipe),
    Tip(R.string.tip_to_top),
    Tip(R.string.tip_hold_speed),
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val prefs: OnboardingPrefs,
    private val home: app.ultraviolet.ui.home.HomePrefs,
    private val playback: app.ultraviolet.settings.PlaybackSettings,
) : ViewModel(screenScope()) {
    private val _intro = MutableStateFlow(false)
    val intro: StateFlow<Boolean> = _intro.asStateFlow()

    val tipsOn: StateFlow<Boolean> = prefs.tipsOn.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** App start: show the intro on a fresh install; an app already in use counts as having seen it. */
    fun checkIntro() = viewModelScope.launch {
        val due = prefs.introDue()
        // (Not due: one asked for with showAgain stays open when the activity is made anew.)
        // A new install starts simpler: named tabs, no stats boxes. Apps already in use keep what they show.
        if (due) {
            _intro.value = true
            home.startWithNavBarLabels()
            playback.startWithoutStats()
        }
    }

    fun showAgain() {
        _intro.value = true
    }

    fun finishIntro() = viewModelScope.launch {
        _intro.value = false
        prefs.setIntroDone(true)
    }

    fun setTipsOn(on: Boolean) = viewModelScope.launch { prefs.setTipsOn(on) }
}

/** The tip of this app run, shared by every list that shows one. */
@HiltViewModel
class TipViewModel @Inject constructor(private val prefs: OnboardingPrefs) : ViewModel(screenScope()) {
    val tipsOn: StateFlow<Boolean> = prefs.tipsOn.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val counter: StateFlow<Int?> = current

    init {
        if (current.value == null && taking.compareAndSet(false, true)) {
            viewModelScope.launch {
                try {
                    current.value = prefs.takeTip()
                } finally {
                    if (current.value == null) taking.set(false) // cancelled: the next screen takes it
                }
            }
        }
    }

    fun next() = viewModelScope.launch { current.value = prefs.takeTip() }

    fun hide() = viewModelScope.launch { prefs.setTipsOn(false) }

    private companion object {
        /** Once per app run (the process), so every page shows the same tip until "Next tip". */
        val current = MutableStateFlow<Int?>(null)
        val taking = java.util.concurrent.atomic.AtomicBoolean(false)
    }
}

/**
 * The first-run intro: a few swipeable pages over the start screen, once (see [Tips.showIntro]), and again from
 * Settings › Start screen. Skip or the last page's button ends it.
 */
@Composable
fun IntroHost(vm: OnboardingViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { vm.checkIntro() }
    val requested by Intro.requested.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        if (requested) {
            Intro.requested.value = false
            vm.showAgain()
        }
    }
    val show by vm.intro.collectAsStateWithLifecycle()
    DisposableEffect(show) {
        Intro.showing.value = show
        onDispose { Intro.showing.value = false }
    }
    if (show) IntroDialog(onDone = { vm.finishIntro() })
}

@Composable
private fun IntroDialog(onDone: () -> Unit) {
    val pager = rememberPagerState { PAGES.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == PAGES.lastIndex
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (!last) TextButton(onClick = onDone) { Text(stringResource(R.string.intro_skip)) } else Spacer(Modifier.height(48.dp))
                }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { index -> IntroPageContent(PAGES[index]) }
                PageDots(count = PAGES.size, current = pager.currentPage, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp))
                Button(
                    onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 480.dp).fillMaxWidth(),
                ) { Text(stringResource(if (last) R.string.intro_start else R.string.intro_next)) }
            }
        }
    }
}

@Composable
private fun IntroPageContent(page: IntroPage) = BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(
        // From the same height on every page, however long its text is: the picture and title don't jump on a swipe.
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, top = maxHeight * INTRO_TOP),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(page.icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(
            stringResource(page.title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 24.dp),
        )
        Text(
            stringResource(page.text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp).widthIn(max = 480.dp),
        )
    }
}

/** How far down the intro's pages start. */
private const val INTRO_TOP = 0.18f

@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 20.dp else 8.dp, label = "dot")
            val color by animateColorAsState(
                if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                label = "dotColor",
            )
            Box(Modifier.size(width = width, height = 8.dp).clip(CircleShape).background(color))
        }
    }
}

/**
 * A tip at the end of a list (the start screen's Following and Browse pages), out of the way of what's above it.
 * The same tip all over the app for this run; "Next tip" moves on, "Hide tips" turns them off (back in Settings).
 */
@Composable
fun TipCard(guest: Boolean, modifier: Modifier = Modifier, vm: TipViewModel = hiltViewModel()) {
    val on by vm.tipsOn.collectAsStateWithLifecycle()
    val counter by vm.counter.collectAsStateWithLifecycle()
    val n = counter
    if (!on || n == null) return
    val tips = TIPS.filter { !guest || !it.needsLogin }
    val tip = tips[Tips.index(n, tips.size)]
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lightbulb, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.tip_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Text(
                stringResource(tip.text),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp),
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    vm.hide()
                    Toast.makeText(context, R.string.tips_hidden, Toast.LENGTH_LONG).show()
                }) { Text(stringResource(R.string.tip_hide)) }
                TextButton(onClick = { vm.next() }) { Text(stringResource(R.string.tip_next)) }
            }
        }
    }
}

/** Settings › Appearance › Start screen: tips on or off, and the intro again. */
internal fun LazyListScope.onboardingSettings() {
    item(key = "onboarding-tips") {
        val vm: OnboardingViewModel = hiltViewModel()
        val on by vm.tipsOn.collectAsStateWithLifecycle()
        SwitchRow(stringResource(R.string.tips_setting), stringResource(R.string.tips_setting_summary), on) { vm.setTipsOn(it) }
    }
    item(key = "onboarding-intro") {
        LinkRow(stringResource(R.string.intro_again), stringResource(R.string.intro_again_summary)) { Intro.requested.value = true }
    }
}
