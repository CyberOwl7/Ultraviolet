package app.ultraviolet.ui.multi

import app.ultraviolet.multi.MultiLayout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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

/**
 * Where each of [n] tiles goes in [space] for [layout], [gap] apart; in landscape the Focus strip goes to the side and
 * the Stack becomes a row. Every arrangement but the portrait Stack (which scrolls, so it may be higher than [space])
 * keeps its tiles 16:9: the whole group is the largest box of its shape that fits, centred, so a short space (chat open,
 * keyboard up) scales the layout down instead of squashing the tiles or pushing the small ones out of sight.
 */
internal fun tileRects(layout: MultiLayout, n: Int, landscape: Boolean, space: Size, gap: Float): List<Rect> {
    if (n <= 0) return emptyList()
    val ratio = groupRatio(layout, n, landscape)
    if (ratio == null) {
        val height = space.width / TILE
        return List(n) { Rect(Offset(0f, it * (height + gap)), Size(space.width, height)) }
    }
    val width = minOf(space.width, space.height * ratio)
    val group = Rect(Offset((space.width - width) / 2, (space.height - width / ratio) / 2), Size(width, width / ratio))
    return when {
        n == 1 -> listOf(group)
        layout == MultiLayout.Focus -> {
            // One large and, beside or under it, a strip with room for FOCUS_SLOTS small ones, those it has centred.
            val (main, strip) = group.split(FOCUS_SLOTS + 1, gap, across = landscape).let { slots ->
                Rect(slots.first().topLeft, slots[FOCUS_SLOTS - 1].bottomRight) to slots.last()
            }
            val slots = strip.split(FOCUS_SLOTS, gap, across = !landscape)
            val shift = (slots.last().topLeft - slots[n - 2].topLeft) / 2f
            listOf(main) + slots.take(n - 1).map { it.translate(shift) }
        }
        // The Grid has two in a line (side by side in landscape, as the Stack; one over the other in portrait), then 2×2.
        layout == MultiLayout.Stack || (n == 2 && landscape) -> group.split(n, gap, across = true)
        n == 2 -> group.split(2, gap, across = false)
        else -> group.split(2, gap, across = false).flatMap { it.split(2, gap, across = true) }.take(n)
    }
}

/** [n] equal parts of this, [gap] apart, side by side ([across]) or one over the other. */
private fun Rect.split(n: Int, gap: Float, across: Boolean): List<Rect> {
    val part = ((if (across) width else height) - gap * (n - 1)) / n
    return List(n) {
        val at = it * (part + gap)
        if (across) Rect(Offset(left + at, top), Size(part, height)) else Rect(Offset(left, top + at), Size(width, part))
    }
}
