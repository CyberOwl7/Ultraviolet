package app.ultraviolet.ui.multi

import app.ultraviolet.multi.MultiLayout
import app.ultraviolet.multi.MultiStreams

/** A stream tile's shape (width / height). */
internal const val TILE = 16f / 9f

/** Small tiles the Focus strip has room for (the most streams minus the large one), so its shape never changes. */
internal const val FOCUS_SLOTS = MultiStreams.MAX - 1

/**
 * The shape (width / height) of the whole group of [n] tiles in [layout], so it can be fitted into any space with
 * every tile 16:9; null for the portrait Stack, which scrolls instead.
 */
internal fun groupRatio(layout: MultiLayout, n: Int, landscape: Boolean): Float? = when {
    n <= 1 -> TILE
    layout == MultiLayout.Focus -> if (landscape) TILE * (FOCUS_SLOTS + 1) / FOCUS_SLOTS else TILE * FOCUS_SLOTS / (FOCUS_SLOTS + 1)
    layout == MultiLayout.Stack -> if (landscape) TILE * n else null
    n == 2 -> if (landscape) TILE * 2 else TILE / 2
    else -> TILE // 2×2
}
