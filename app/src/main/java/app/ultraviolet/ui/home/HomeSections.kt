package app.ultraviolet.ui.home

import kotlin.math.roundToInt

/** The categories within a start-screen page: the bar on top, swiped through in their own zone (see [SwipeZones]). */
enum class HomeSection { Live, Activity, Offline, TopCategories, Recommendations, Networking, Mod, Settings }

/**
 * The sections of [page]. Guests can't load schedules, recommendations or their network (all need Helix), so they
 * only get the sections that work without an account.
 */
fun sectionsOf(page: HomePage, guest: Boolean): List<HomeSection> = when (page) {
    HomePage.Following -> if (guest) listOf(HomeSection.Live, HomeSection.Offline) else listOf(HomeSection.Live, HomeSection.Activity, HomeSection.Offline)
    HomePage.Browse -> if (guest) listOf(HomeSection.TopCategories) else listOf(HomeSection.TopCategories, HomeSection.Recommendations, HomeSection.Networking)
    HomePage.Moderation -> listOf(HomeSection.Mod)
    HomePage.Settings -> listOf(HomeSection.Settings)
}

/** Where stream cards put the channel's avatar on the preview, or [Off]. */
enum class AvatarCorner { Off, TopStart, TopEnd, BottomStart, BottomEnd }

/**
 * The start screen's horizontal swipes, split by where the finger lands at [split] (a fraction of the height, from
 * the top). Each zone swipes the bar on its side: the page tab bar's side changes pages, the other the page's
 * categories (whose bar is always on top). With the tab bar on top too, the top zone changes pages (that bar is the
 * upper one). [inverted] turns that around for those who prefer it the other way.
 */
data class SwipeZones(val split: Float = DEFAULT_SPLIT, val inverted: Boolean = false) {
    /** Whether a swipe starting at [y] (of [height]) moves the pages (true) or the categories (false). */
    fun swipesPages(y: Float, height: Float, tabBarAtTop: Boolean): Boolean {
        if (height <= 0f) return true // not measured yet: pages, as before the zones followed the bars
        val top = y < height * split
        return (top == tabBarAtTop) != inverted
    }

    /** Whether the top zone changes pages (for describing the zones). */
    fun pagesOnTop(tabBarAtTop: Boolean): Boolean = tabBarAtTop != inverted

    companion object {
        const val DEFAULT_SPLIT = 0.5f
        const val MIN_SPLIT = 0.2f
        const val MAX_SPLIT = 0.8f
        fun clampSplit(split: Float) = split.coerceIn(MIN_SPLIT, MAX_SPLIT)
    }
}

/**
 * The page a swipe settles on: one page on from [startPage] in the fling's direction when [velocity] (px/s, positive =
 * finger moving right = back) passes [threshold], otherwise the page nearest to [position]; never more than one page
 * from where it started.
 */
fun settlePage(position: Float, startPage: Int, velocity: Float, threshold: Float, pageCount: Int): Int {
    val target = when {
        velocity <= -threshold -> startPage + 1
        velocity >= threshold -> startPage - 1
        else -> position.roundToInt()
    }
    return target.coerceIn(startPage - 1, startPage + 1).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
}
