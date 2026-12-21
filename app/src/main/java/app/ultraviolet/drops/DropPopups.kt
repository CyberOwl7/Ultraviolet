package app.ultraviolet.drops

/**
 * What pops up at the bottom edge of the player for a moment: progress on [drop] ([outcome] null), or that it was
 * earned and what came of it.
 */
data class DropPopup(val drop: ChannelDrop, val outcome: DropNote.Kind? = null)

/**
 * Tells when a channel's drop progress is worth a pop-up: once [STEP_MINUTES] more minutes came in since the last one
 * (or since the drop was first seen, which shows nothing by itself). Not thread-safe: fed by one collector.
 */
class DropSteps {
    /** Drop ID → the minutes it had when last shown (or first seen). */
    private val last = mutableMapOf<String, Int>()

    fun next(drop: ChannelDrop): DropPopup? {
        val minutes = drop.currentMinutes
        val before = last[drop.dropId]
        if (before == null || minutes < before) {
            last[drop.dropId] = minutes
            return null
        }
        if (minutes - before < STEP_MINUTES) return null
        last[drop.dropId] = minutes
        // All minutes there: the claim follows at once and has a pop-up of its own (Drops.finished).
        if (minutes >= drop.requiredMinutes && drop.campaign?.canClaim == true) return null
        return DropPopup(drop)
    }

    companion object {
        const val STEP_MINUTES = 5
    }
}
