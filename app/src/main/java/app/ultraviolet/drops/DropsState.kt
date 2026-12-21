package app.ultraviolet.drops

import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.gql.DropsInventory
import app.ultraviolet.twitch.gql.TimedDrop
import app.ultraviolet.twitch.live.DropEvent
import kotlinx.serialization.Serializable

/** One entry of the Drops window's notification list (kept on the phone, per twitch.tv account). */
@Serializable
data class DropNote(
    val id: String,
    val kind: Kind,
    val dropName: String,
    val gameName: String = "",
    val campaignName: String = "",
    val imageUrl: String? = null,
    val atMs: Long,
    val read: Boolean = false,
) {
    enum class Kind {
        /** Earned; waiting to be claimed (auto-claim off). */
        Ready,
        Claimed,
        /** Earned, but Twitch refused the app's claim: claim it on Twitch's inventory page. */
        ClaimOnTwitch,
    }

    /** The note's line (one `%s`: the drop's name). */
    @get:StringRes
    val textRes: Int
        get() = when (kind) {
            Kind.Claimed -> R.string.drops_note_claimed
            Kind.Ready -> R.string.drops_note_ready
            Kind.ClaimOnTwitch -> R.string.drops_note_claim_on_twitch
        }
}

/** The drop earned by watching one channel, for the pop-up on its player. */
data class ChannelDrop(
    val dropId: String,
    val campaign: DropCampaign?,
    val drop: TimedDrop?,
    val currentMinutes: Int,
    val requiredMinutes: Int,
) {
    val fraction: Float get() = if (requiredMinutes <= 0) 0f else (currentMinutes.toFloat() / requiredMinutes).coerceIn(0f, 1f)
    val claimable: Boolean get() = drop?.claimable == true && campaign?.canClaim != false
}

/** The drops logic without Android (unit-tested). */
object DropsState {
    /**
     * [inventory] with what came live since it was read: minutes from [progress] (never fewer than the inventory's),
     * claim IDs from [instances] (drop ID → instance ID) and the drops claimed here meanwhile ([claimed], drop IDs).
     */
    fun apply(
        inventory: DropsInventory,
        progress: Map<String, DropEvent.Progress>,
        instances: Map<String, String>,
        claimed: Set<String>,
    ): DropsInventory {
        if (progress.isEmpty() && instances.isEmpty() && claimed.isEmpty()) return inventory
        return inventory.copy(
            inProgress = inventory.inProgress.map { c ->
                c.copy(
                    drops = c.drops.map { d ->
                        when {
                            d.id in claimed -> d.copy(claimed = true, currentMinutes = d.requiredMinutes)
                            d.claimed -> d
                            else -> {
                                val p = progress[d.id]
                                val instance = d.instanceId ?: instances[d.id]
                                // Twitch said it's earned (a claim ID came live): all its minutes are there.
                                val earned = d.instanceId == null && instances[d.id] != null
                                val minutes = if (earned) d.requiredMinutes else maxOf(d.currentMinutes, p?.currentMinutes ?: 0)
                                d.copy(
                                    currentMinutes = minutes,
                                    instanceId = instance,
                                    // A drop whose minutes come in is being earned: what it waited for is done.
                                    preconditionsMet = if (p != null) true else d.preconditionsMet,
                                )
                            }
                        }
                    },
                )
            },
        )
    }

    /**
     * What [channelId] earns: the drop the latest progress event or Twitch's session answer named for it
     * ([dropId], [minutes]/[required] from there), found in [inventory] when it's known there.
     */
    fun channelDrop(inventory: DropsInventory?, dropId: String?, minutes: Int, required: Int): ChannelDrop? {
        if (dropId == null) return null
        val found = inventory?.drop(dropId)
        val drop = found?.second
        // A claimed one is done; the next drop's progress comes with the next event or read.
        if (drop?.claimed == true) return null
        val req = drop?.requiredMinutes?.takeIf { it > 0 } ?: required
        if (req <= 0 && drop == null) return null
        return ChannelDrop(dropId, found?.first, drop, maxOf(minutes, drop?.currentMinutes ?: 0).coerceAtMost(req.coerceAtLeast(0)), req)
    }

    /** Drops in [inventory] to claim now: earned, not claimed, not [tried] (instance IDs) already. */
    fun toClaim(inventory: DropsInventory, tried: Set<String>): List<Pair<DropCampaign, TimedDrop>> =
        inventory.claimable.filter { (_, d) -> d.instanceId !in tried }

    /** [notes] with [note] first, the oldest beyond [max] dropped; a note with the same ID is replaced. */
    fun add(notes: List<DropNote>, note: DropNote, max: Int = 50): List<DropNote> =
        (listOf(note) + notes.filterNot { it.id == note.id }).take(max)

    /**
     * The campaigns of [inventory] worth lurking for: active, in a known game, not ended, the account linked (or
     * unknown), with a drop still to earn by watching; the one ending soonest first.
     */
    fun farmTargets(inventory: DropsInventory?, nowMillis: Long): List<DropCampaign> =
        inventory?.inProgress.orEmpty()
            .filter { c ->
                c.active && !c.gameId.isNullOrBlank() && c.accountLinked != false &&
                    (c.endAtMillis ?: Long.MAX_VALUE) > nowMillis &&
                    c.current?.let { d -> (d.endAtMillis ?: Long.MAX_VALUE) > nowMillis } == true
            }
            .sortedBy { it.endAtMillis ?: Long.MAX_VALUE }

    /**
     * [inventory] without the campaigns the viewer chose to hide ([hidden], campaign IDs) because their game account
     * isn't linked. One linked since then (on Twitch or the game's page) shows again.
     */
    fun hide(inventory: DropsInventory, hidden: Set<String>): DropsInventory {
        if (hidden.isEmpty()) return inventory
        fun shown(c: DropCampaign) = c.canClaim || c.id !in hidden
        return inventory.copy(inProgress = inventory.inProgress.filter(::shown), available = inventory.available.filter(::shown))
    }

    /** The drop IDs of [hidden] campaigns in [inventory] (their progress doesn't pop up either). */
    fun hiddenDrops(inventory: DropsInventory?, hidden: Set<String>): Set<String> =
        if (inventory == null || hidden.isEmpty()) emptySet()
        else inventory.inProgress.filter { !it.canClaim && it.id in hidden }.flatMap { c -> c.drops.map { it.id } }.toSet()

    /**
     * The campaign in progress to remind about: its drops can't be claimed until the game account is linked. Not one
     * hidden (already out of [inventory]) or put off for now ([later], campaign IDs); one with a drop earned first.
     */
    fun linkReminder(inventory: DropsInventory?, later: Set<String>): DropCampaign? =
        inventory?.inProgress.orEmpty()
            .filter { !it.canClaim && it.active && it.id !in later && it.drops.any { d -> !d.claimed } }
            .sortedByDescending { c -> c.drops.any { it.claimable } }
            .firstOrNull()
}
