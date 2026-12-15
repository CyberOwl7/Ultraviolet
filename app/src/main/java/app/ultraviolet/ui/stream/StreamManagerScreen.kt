package app.ultraviolet.ui.stream

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import app.ultraviolet.ui.nav.cardScreen
import app.ultraviolet.R
import kotlinx.serialization.Serializable

/** Stream manager: your own channel (title, category, polls, ads, raids…) and the OBS remote. */
@Serializable data object StreamManagerRoute

/** This area's screens; called from AppNav, so new routes only touch this package. */
fun NavGraphBuilder.streamManagerGraph(nav: NavController) {
    cardScreen<StreamManagerRoute> { StreamManagerScreen(onBack = { nav.popBackStack() }) }
}

private enum class StreamTab(val label: Int) {
    Overview(R.string.stream_tab_overview),
    Info(R.string.stream_tab_info),
    Polls(R.string.stream_tab_polls),
    Rewards(R.string.stream_tab_rewards),
    Raid(R.string.stream_tab_raid),
    Activity(R.string.stream_tab_activity),
    Obs(R.string.stream_tab_obs),
}

/**
 * The stream manager for the logged-in account's own channel. Tabs keep their typed-in state when switching
 * (saveable state holder); the Twitch tabs share [StreamManagerViewModel], the OBS tab has [ObsViewModel].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamManagerScreen(
    onBack: () -> Unit,
    vm: StreamManagerViewModel = hiltViewModel(),
    obsVm: ObsViewModel = hiltViewModel(),
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val saveable = rememberSaveableStateHolder()

    // Viewer count and ad schedule are polled only while the screen is visible.
    LifecycleStartEffect(vm) {
        vm.onVisible()
        onStopOrDispose { vm.onHidden() }
    }

    LaunchedEffect(vm) {
        vm.messages.collect { m ->
            val result = snackbar.showSnackbar(
                message = m.text.resolveWith(context),
                actionLabel = m.actionLabel?.resolveWith(context),
                duration = if (m.url != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && m.url != null) runCatching { uri.openUri(m.url) }
        }
    }
    LaunchedEffect(obsVm) {
        obsVm.messages.collect { snackbar.showSnackbar(it.resolveWith(context)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stream_manager_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryScrollableTabRow(selectedTabIndex = tab) {
                StreamTab.entries.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(t.label)) })
                }
            }
            val current = StreamTab.entries[tab]
            saveable.SaveableStateProvider(current.name) {
                when (current) {
                    StreamTab.Overview -> OverviewTab(vm, obsVm, openObs = { tab = StreamTab.Obs.ordinal })
                    StreamTab.Info -> InfoTab(vm)
                    StreamTab.Polls -> PollsTab(vm)
                    StreamTab.Rewards -> RewardsTab(vm)
                    StreamTab.Raid -> RaidTab(vm)
                    StreamTab.Activity -> ActivityTab(vm)
                    StreamTab.Obs -> ObsTab(obsVm)
                }
            }
        }
    }
}

/** [UiText.resolve] outside composition (snackbars are shown from a coroutine). */
private fun UiText.resolveWith(context: android.content.Context): String = when (this) {
    is UiText.Res -> context.getString(id, *args.toTypedArray())
    is UiText.Raw -> text
}

/** Shows [vm]'s lifetime-only state: collected with the lifecycle like everywhere else in the app. */
@Composable
internal fun <T> kotlinx.coroutines.flow.StateFlow<T>.collected(): T {
    val v by collectAsStateWithLifecycle()
    return v
}
