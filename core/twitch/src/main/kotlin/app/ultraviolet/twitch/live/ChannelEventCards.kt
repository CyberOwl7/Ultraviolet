package app.ultraviolet.twitch.live

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.chat.NoticeStacks
import app.ultraviolet.twitch.chat.durationText
import app.ultraviolet.twitch.stream.ChannelChange
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import app.ultraviolet.twitch.text.CoreTexts

/**
 * Rows for one channel's chat about the channel itself: follows, ad breaks, the stream starting and ending, its title and
 * category, rewards and goals. Some come over both Hermes and EventSub (the user's own channel): use the same one of
 * these for both, so each is told once.
 */
class ChannelEventCards(channelId: String, now: () -> Long = System::currentTimeMillis) : CardMaker(channelId, now) {
    private class Reward(val title: String?, val cost: Long?, val enabled: Boolean?, val paused: Boolean?)

    private var adAt = 0L
    private var live: Boolean? = null
    private var title: String? = null
    private var category: String? = null
    private val rewards = HashMap<String, Reward>()

    @Synchronized
    fun of(e: PlaybackEvent): ChatEvent.Notice? = when (e) {
        is PlaybackEvent.Commercial -> ad(e.lengthSeconds, e.scheduled)
        is PlaybackEvent.StreamUp -> stream(true)
        is PlaybackEvent.StreamDown -> stream(false)
        is PlaybackEvent.ViewCount -> null
    }

    @Synchronized
    fun of(e: StreamEvent): ChatEvent.Notice? = when (e) {
        is StreamEvent.AdBreakBegan ->
            ad(e.durationSeconds, e.isAutomatic, e.requesterName.ifBlank { null })
        is StreamEvent.StreamOnline -> stream(true)
        is StreamEvent.StreamOffline -> stream(false)
        is StreamEvent.Followed -> card(
            NoticeCategory.FOLLOW, "follow-${e.user.id}-${e.at}", NoticeStacks.text(NoticeStacks.FOLLOW, listOf(e.user.name)),
            userId = e.user.id, login = e.user.login, name = e.user.name, params = mapOf(NoticeInfo.STACK to NoticeStacks.FOLLOW),
        )
        // Gifts always have a notice in chat; a sub has one once it is shared there (ChatReducer then drops this one).
        is StreamEvent.Subscribed -> if (e.isGift) null else card(
            NoticeCategory.SUB, "sub-${e.user.id}-${e.at}", CoreText.SUBSCRIBED_AT_TIER(e.user.name, (e.tier.toIntOrNull() ?: 1000) / 1000),
            userId = e.user.id, login = e.user.login, name = e.user.name, params = mapOf(NoticeInfo.UNSHARED to "1"),
        )
        else -> null // chat has its own notices or lines for these
    }

    @Synchronized
    fun of(e: ChannelChange): ChatEvent.Notice? = when (e) {
        is ChannelChange.Info -> info(e.title, e.category)
        is ChannelChange.SubscriptionEnded -> card(
            NoticeCategory.FOLLOW, "unsub-${e.userId}-${e.at}", (if (e.isGift) CoreText.GIFTED_SUB_ENDED else CoreText.SUB_ENDED)(e.name),
            userId = e.userId, login = e.login, name = e.name,
        )
        is ChannelChange.RewardListed -> rewardListed(e.added, e.rewardId, e.title, e.cost)
        is ChannelChange.RewardUpdated -> rewardChanged(e.rewardId, Reward(e.title, e.cost, e.enabled, e.paused))
        is ChannelChange.RedemptionDone -> card(
            NoticeCategory.REWARD, "redemption-${e.id}-${e.refunded}",
            if (e.refunded) CoreText.REDEMPTION_REFUNDED(e.title, e.userName) else CoreText.REDEMPTION_DONE(e.title, e.userName),
        )
        is ChannelChange.Charity -> card(
            NoticeCategory.CHARITY, "charity-${e.id}-${e.started}",
            if (e.started) CoreText.CHARITY_STARTED(e.name) else CoreText.CHARITY_ENDED(e.name),
            detail = if (e.amount.isEmpty()) "" else (if (e.started) CoreText.CHARITY_GOAL else CoreText.CHARITY_RAISED)(e.amount),
        )
        is ChannelChange.ShoutoutReceived -> card(
            NoticeCategory.SHOUTOUT, "shouted-${e.userId}-${e.at}", CoreText.SHOUTOUT_FROM(e.name),
            detail = if (e.viewers > 0) CoreCount.SEEN_BY(e.viewers) else "",
            userId = e.userId, login = e.login, name = e.name, params = mapOf(RECEIVED to "1"),
        )
    }

    @Synchronized
    fun of(e: LiveEvent): ChatEvent.Notice? = when (e) {
        is LiveEvent.StreamInfoChanged -> {
            // Twitch's old values, where nothing was heard yet: then what changed is known the first time too.
            if (title == null) title = e.oldTitle
            if (category == null) category = e.oldCategory
            info(e.title, e.category)
        }
        is LiveEvent.RewardListed -> rewardListed(e.added, e.rewardId, e.title, e.cost)
        is LiveEvent.RewardUpdated -> rewardChanged(e.state.rewardId, e.state.toReward())
        is LiveEvent.Redeemed -> {
            // Nothing to tell, but it says how the reward is now: what a later change is measured by.
            e.rewardState?.let { if (it.rewardId !in rewards) rewards[it.rewardId] = it.toReward() }
            null
        }
        is LiveEvent.CommunityGoalChanged -> communityGoal(e)
        is LiveEvent.GoalChanged -> goal(e)
        is LiveEvent.PointsEarned -> earned(e)
        is LiveEvent.ClaimAvailable -> card(NoticeCategory.POINTS, "claim-${e.claimId}", CoreText.BONUS_READY())
        else -> null
    }

    private fun ad(seconds: Int, scheduled: Boolean, by: String? = null): ChatEvent.Notice? {
        val at = now()
        if (at - adAt < SAME_AD_MS) return null
        adAt = at
        val length = if (seconds > 0) durationText(seconds) else null
        val text = when {
            scheduled -> if (length != null) CoreText.AD_BREAK_OF_SCHEDULED(length) else CoreText.AD_BREAK_SCHEDULED()
            by != null -> if (length != null) CoreText.AD_BREAK_OF_BY(length, by) else CoreText.AD_BREAK_BY(by)
            else -> if (length != null) CoreText.AD_BREAK_OF(length) else CoreText.AD_BREAK()
        }
        return card(NoticeCategory.AD_BREAK, "ad-$at", text)
    }

    private fun stream(up: Boolean): ChatEvent.Notice? {
        if (live == up) return null
        live = up
        return card(NoticeCategory.STREAM, "stream-$up-${now()}", if (up) CoreText.STREAM_STARTED() else CoreText.STREAM_ENDED())
    }

    private fun info(newTitle: String, newCategory: String): ChatEvent.Notice? {
        val oldTitle = title
        val oldCategory = category
        title = newTitle
        category = newCategory
        val what = listOfNotNull(
            if (newTitle == oldTitle || newTitle.isBlank()) null else CoreText.NEW_TITLE(newTitle),
            if (newCategory == oldCategory || newCategory.isBlank()) null else CoreText.NEW_CATEGORY(newCategory),
        )
        return if (what.isEmpty()) null else card(NoticeCategory.STREAM, "info-${now()}", what.joinToString(" · "))
    }

    private fun RewardState.toReward() = Reward(title, cost, enabled, paused)

    private fun rewardListed(added: Boolean, id: String, title: String, cost: Long): ChatEvent.Notice? {
        if (added) rewards[id] = Reward(title, cost, enabled = true, paused = false) else rewards.remove(id)
        return card(NoticeCategory.REWARD, "reward-$id-$added", if (added) CoreText.REWARD_NEW(title, CoreCount.POINTS(cost)) else CoreText.REWARD_REMOVED(title))
    }

    /** What is different about a reward since it was last heard of; it also changes with every redemption (its stock, its rest). */
    private fun rewardChanged(id: String, r: Reward): ChatEvent.Notice? {
        val old = rewards[id]
        rewards[id] = Reward(r.title ?: old?.title, r.cost ?: old?.cost, r.enabled ?: old?.enabled, r.paused ?: old?.paused)
        if (old == null) return null
        fun <T : Any> differs(before: T?, after: T?) = before != null && after != null && before != after
        val name = r.title ?: old.title ?: return null
        val what = listOfNotNull(
            old.title?.takeIf { differs(it, r.title) }?.let { CoreText.REWARD_WAS(it) },
            if (differs(old.cost, r.cost)) CoreCount.REWARD_NOW_COSTS(r.cost ?: 0) else null,
            if (differs(old.enabled, r.enabled)) (if (r.enabled == true) CoreText.REWARD_ON() else CoreText.REWARD_OFF()) else null,
            if (differs(old.paused, r.paused)) (if (r.paused == true) CoreText.REWARD_PAUSED() else CoreText.REWARD_UNPAUSED()) else null,
        )
        return if (what.isEmpty()) null else card(NoticeCategory.REWARD, "reward-$id-${now()}", CoreText.REWARD_CHANGED(name, what.joinToString(", ")))
    }

    private fun communityGoal(e: LiveEvent.CommunityGoalChanged): ChatEvent.Notice? {
        val (step, text) = when {
            e.step == "deleted" -> "deleted" to CoreText.COMMUNITY_GOAL_REMOVED(e.title)
            e.step == "created" -> "created" to CoreText.COMMUNITY_GOAL_NEW(e.title, CoreCount.POINTS(e.points))
            // Else a gift of points, which has its own line.
            e.status != "ENDED" && e.status != "FULFILLED" -> return null
            e.given >= e.points -> "ended" to CoreText.COMMUNITY_GOAL_REACHED(e.title)
            else -> "ended" to CoreText.COMMUNITY_GOAL_OVER(e.title)
        }
        return card(NoticeCategory.REWARD, "cgoal-${e.id}-$step", text)
    }

    private fun goal(e: LiveEvent.GoalChanged): ChatEvent.Notice? {
        val target = e.target.toLong()
        val what = when (e.type) {
            "FOLLOWERS" -> CoreCount.FOLLOWERS(target)
            "SUBSCRIPTIONS" -> CoreCount.SUBS(target)
            "NEW_SUBS", "NEW_SUBSCRIPTIONS" -> CoreCount.NEW_SUBS(target)
            else -> CoreTexts.source.number(target) + " " + e.type.lowercase().replace('_', ' ')
        }
        val text = when (e.step) {
            "created" -> CoreText.GOAL_NEW(what)
            "achieved" -> CoreText.GOAL_REACHED(what)
            "finished" -> if (e.current >= e.target) CoreText.GOAL_OVER(what) else CoreText.GOAL_OVER_AT(CoreTexts.source.number(e.current.toLong()), what)
            else -> return null // counted up by a follow or a sub
        }
        return card(NoticeCategory.GOAL, "goal-${e.id}-${e.step}", text, e.description)
    }

    private fun earned(e: LiveEvent.PointsEarned): ChatEvent.Notice? {
        val text = when (e.reason.uppercase()) {
            "WATCH_STREAK" -> return null // has its own card (StreakEarned)
            "WATCH" -> CoreCount.EARNED_WATCHING(e.amount)
            "CLAIM" -> CoreCount.EARNED_BONUS(e.amount)
            "RAID" -> CoreCount.EARNED_RAID(e.amount)
            "FOLLOW" -> CoreCount.EARNED_FOLLOWING(e.amount)
            else -> CoreCount.EARNED_FOR(e.amount, e.reason.lowercase().replace('_', ' '))
        }
        return card(NoticeCategory.POINTS, "points-${now()}-${e.reason}", text)
    }

    companion object {
        /** In [NoticeInfo.params]: a shoutout this channel got, not one it gave. */
        const val RECEIVED = "received"
        /** Hermes and EventSub tell the same ad break within seconds. */
        private const val SAME_AD_MS = 25_000L
    }
}
