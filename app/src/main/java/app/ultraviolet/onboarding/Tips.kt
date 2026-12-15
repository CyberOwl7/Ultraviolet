package app.ultraviolet.onboarding

/**
 * When the first-run intro shows, and which tip comes next. Plain Kotlin (tested in OnboardingTest); the tip texts
 * are in ui/onboarding (TIPS), counted by position.
 */
object Tips {
    /** Tips are counted on without end and picked modulo the list, so adding tips later keeps the rotation going. */
    fun next(counter: Int): Int = if (counter == Int.MAX_VALUE) 0 else counter + 1

    /** The tip at [counter] in a list of [count] (0 for an empty list). */
    fun index(counter: Int, count: Int): Int = if (count <= 0) 0 else Math.floorMod(counter, count)

    /**
     * Whether to show the intro, given what was saved ([done], null when nothing was) and when the app was installed
     * and last updated. Only a fresh install shows it by itself: an app that was updated (installed before the intro
     * existed, or before this version) has been in use. It can always be shown again from Settings.
     */
    fun showIntro(done: Boolean?, firstInstallMs: Long, lastUpdateMs: Long): Boolean =
        done?.not() ?: (lastUpdateMs <= firstInstallMs)
}
