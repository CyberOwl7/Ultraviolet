package app.ultraviolet.ui.stream

import app.ultraviolet.twitch.live.RaidEvent

/**
 * Tells which of Twitch's messages about raids out of [channelId] (the user's own channel) still say something new:
 * countdown messages on their way when a raid went or was called off would bring it back. Pure, not thread-safe.
 */
internal class OwnRaid(private val channelId: String) {
    /** The raid heard about last. */
    private var heard: String? = null
    /** The raid that is over. */
    private var over: String? = null

    /** The raid counting down after [e], or that it is over; [Unchanged] when [e] says nothing new. */
    fun next(e: RaidEvent): Change {
        val r = e.raid
        if (r.sourceId.isNotEmpty() && r.sourceId != channelId) return Unchanged
        return when (e) {
            is RaidEvent.Update -> {
                if (r.id == over) return Unchanged
                heard = r.id
                Pending(RaidTarget(r.targetId, r.targetLogin, r.targetName))
            }
            is RaidEvent.Go, is RaidEvent.Cancelled -> {
                // Of an earlier raid: the one counting down now goes on.
                if (heard != null && heard != r.id) return Unchanged
                heard = r.id
                over = r.id
                Over
            }
        }
    }

    /** The raid heard about went or was called off, as another way than its messages told (Helix, EventSub). */
    fun ended() {
        if (heard != null) over = heard
    }

    sealed interface Change
    data class Pending(val target: RaidTarget) : Change
    data object Over : Change
    data object Unchanged : Change
}
