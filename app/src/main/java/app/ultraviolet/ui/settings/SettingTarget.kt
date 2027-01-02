package app.ultraviolet.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.ultraviolet.ui.common.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The setting a search result leads to, by its [name] on the page: its row comes into view and lights up briefly. */
@Stable
internal class SettingTarget(val name: String) {
    var found by mutableStateOf(false)
}

internal val LocalSettingTarget = staticCompositionLocalOf<SettingTarget?> { null }

/** Goes down the page until the row of [target] is there; a text that is no row of its own leaves the page at its top. */
internal suspend fun LazyListState.look(target: SettingTarget) {
    // A row says it is there once it was laid out: a frame for that, one for its effect.
    suspend fun settle() = repeat(2) { withFrameNanos {} }
    // (Before it was laid out once, a list says there is nothing to scroll to.)
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > 0 }
    settle()
    while (!target.found && canScrollForward) {
        scrollBy(layoutInfo.viewportSize.height * 0.7f)
        settle()
    }
    if (!target.found) scrollToItem(0)
}

/** On the name of a setting or a heading ([name]): what [LocalSettingTarget] looks for. */
@Composable
internal fun Modifier.searchTarget(name: String): Modifier {
    val target = LocalSettingTarget.current ?: return this
    if (SettingsSearch.clean(name) != target.name) return this
    val bring = remember { BringIntoViewRequester() }
    val glow = remember { Animatable(0f) }
    var size by remember { mutableStateOf<IntSize?>(null) }
    val color = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    LaunchedEffect(target) {
        val s = snapshotFlow { size }.filterNotNull().first()
        if (target.found) return@LaunchedEffect
        target.found = true
        // With room around it, so that it isn't under the tab bar.
        val room = with(density) { ROOM.toPx() }
        bring.bringIntoView(Rect(0f, -room, s.width.toFloat(), s.height + room))
        glow.animateTo(1f, Motion.enter())
        delay(GLOW_MS)
        glow.animateTo(0f, Motion.exit())
    }
    return bringIntoViewRequester(bring).onPlaced { size = it.size }.drawBehind {
        val edge = 8.dp.toPx()
        drawRoundRect(
            color.copy(alpha = 0.16f * glow.value),
            Offset(-edge, -edge),
            Size(this.size.width + 2 * edge, this.size.height + 2 * edge),
            CornerRadius(12.dp.toPx()),
        )
    }
}

private val ROOM = 120.dp
private const val GLOW_MS = 1_200L
