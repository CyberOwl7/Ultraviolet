package app.ultraviolet.drops

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.streaks.BackgroundLurk
import app.ultraviolet.streaks.BackgroundPlayer
import app.ultraviolet.streaks.LurkCandidate
import app.ultraviolet.streaks.LurkPick
import app.ultraviolet.streaks.LurkPlan
import app.ultraviolet.streaks.LurkPurpose
import app.ultraviolet.streaks.LurkSlot
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.gql.DropCampaign
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.twitch.orElse
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drops › Farm drops: while auto-lurk is on, one background lurk lane plays a live channel that earns a drop of a
 * campaign the user has started ([Drops.farmTargets], ending soonest first). Run by StreakWorker after the streak
 * and auto-lurk list picks, so those come first; a drops lurk takes over from a lurk by turns and gives way to a
 * streak ([LurkPlan.replaces]).
 *
 * Which channels earn a campaign: Twitch's website asks a query whose hash isn't known here, so candidates are the
 * campaign game's live streams (Helix, most viewers first; those tagged "DropsEnabled" before the rest). Once a
 * drops lurk has played [CHECK_AFTER_MS], what Twitch says the channel earns ([Drops.readSession], plus the live
 * progress events) decides: a channel earning none of the campaign's drops is stopped and left alone for
 * [BAD_CHANNEL_MS], and the next check picks another.
 */
@Singleton
class DropFarm @Inject constructor(
    private val drops: Drops,
    private val prefs: DropsPrefs,
    private val helix: HelixClient,
    private val lurk: BackgroundLurk,
    private val player: BackgroundPlayer,
    private val streaks: WatchStreaks,
) {
    /** Channel ID → until when it isn't tried again (it didn't earn the campaign's drops). */
    private val bad = ConcurrentHashMap<String, Long>()

    /** Channel ID → the campaign its drops lurk is for. */
    private val farming = ConcurrentHashMap<String, String>()

    /** Whether farming is wanted now: the switch, and the twitch.tv login drops need. */
    suspend fun wanted(): Boolean = prefs.current().farm && drops.hasLogin.value

    /**
     * From StreakWorker: checks the running drops lurk, or starts one when a lane is free (or a lurk by turns can make
     * way). [farm]: farming is wanted now (auto-lurk on and [wanted]); false ends a drops lurk still playing.
     */
    suspend fun step(farm: Boolean) {
        val running = lurk.sessions.value.filter { it.purpose == LurkPurpose.Drops }
        if (!farm) {
            // Turned off (auto-lurk, the switch, or the web login went): the drops lurk ends.
            running.forEach { lurk.stop(it.channelId) }
            return
        }
        val targets = drops.farmTargets()
        if (running.isNotEmpty()) {
            running.forEach { check(it, targets) }
            return
        }
        if (targets.isEmpty()) {
            DebugLog.log(TAG, "Farm: no campaign in progress with a drop to earn")
            return
        }
        start(targets)
    }

    private suspend fun check(session: BackgroundLurk.Session, targets: List<DropCampaign>) {
        val campaignId = farming[session.channelId]
        val campaign = targets.firstOrNull { it.id == campaignId }
        if (campaign == null) {
            // Its campaign is done (all earned), ended, or unknown after a restart: make room for the next.
            DebugLog.log(TAG, "Farm: campaign done or unknown, ending its lurk")
            stopFarming(session.channelId)
            return
        }
        if (System.currentTimeMillis() - session.startedAt < CHECK_AFTER_MS) return
        drops.readSession(session.channelId)
        val earning = drops.earningIn(session.channelId)
        if (earning == null || campaign.drops.none { it.id == earning }) {
            DebugLog.log(TAG, "Farm: the channel doesn't earn this campaign's drops, trying another")
            bad[session.channelId] = System.currentTimeMillis() + BAD_CHANNEL_MS
            stopFarming(session.channelId)
        }
    }

    private fun stopFarming(channelId: String) {
        farming.remove(channelId)
        lurk.stop(channelId)
    }

    private suspend fun start(targets: List<DropCampaign>) {
        val now = System.currentTimeMillis()
        bad.entries.removeIf { it.value < now }
        val skip = streaks.lurkStopped() + lurk.failedStreams()
        for (campaign in targets) {
            val gameId = campaign.gameId ?: continue
            val streams = catching { helix.getStreamsByGames(listOf(gameId), first = STREAMS_PER_GAME).data }.orElse { e ->
                DebugLog.warn(TAG, "Farm: live streams not read (${e.javaClass.simpleName})")
                return
            }
            val candidates = order(streams).filter { !bad.containsKey(it.userId) && it.id !in skip }.take(TRIES_PER_CAMPAIGN)
            for (stream in candidates) {
                val pick = LurkPick(
                    LurkCandidate(stream.userId, stream.id, 0L, streakNeeded = false, streakListed = false, lurkListed = false),
                    LurkPurpose.Drops,
                )
                val slot = LurkPlan.slotFor(pick, lurk.running(), player.free()) ?: return // no lane for it now
                val replace = (slot as? LurkSlot.Replace)?.channelId
                farming[stream.userId] = campaign.id
                if (lurk.tryStart(stream, LurkPurpose.Drops, replace)) {
                    DebugLog.log(TAG, "Farm: lurking for a drops campaign (${campaign.gameName})")
                    return
                }
                farming.remove(stream.userId)
            }
        }
        DebugLog.log(TAG, "Farm: no channel to lurk for drops now")
    }

    companion object {
        private const val TAG = "drops"
        /** A drops lurk plays this long before Twitch is asked what the channel earns. */
        const val CHECK_AFTER_MS = 5 * 60_000L
        const val BAD_CHANNEL_MS = 2 * 60 * 60_000L
        private const val STREAMS_PER_GAME = 30
        private const val TRIES_PER_CAMPAIGN = 3

        /** [streams] tagged "DropsEnabled" first, otherwise as Twitch sent them (most viewers first). */
        internal fun order(streams: List<Stream>): List<Stream> =
            streams.sortedByDescending { s -> s.tags.any { it.replace(" ", "").equals("DropsEnabled", ignoreCase = true) } }
    }
}
