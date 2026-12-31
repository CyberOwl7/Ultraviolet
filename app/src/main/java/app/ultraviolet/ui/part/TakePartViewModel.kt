package app.ultraviolet.ui.part

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.publicapi.CommunityGoal
import app.ultraviolet.twitch.publicapi.ResubOffer
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerBet
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.publicapi.ViewerPart
import app.ultraviolet.twitch.publicapi.ViewerPoll
import app.ultraviolet.ui.chat.DismissedBanners
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Pure rules for [TakePartViewModel] (unit-tested): what the viewer did here, before Twitch's next answer has it. */
object PartRules {
    /**
     * Twitch's [fresh] answer over what was [known]: predictions it no longer lists stay, and points just put in (or
     * votes just given) aren't taken back by an answer from a moment earlier.
     */
    fun merge(known: ViewerPart?, fresh: ViewerPart): ViewerPart {
        if (known == null) return fresh
        val bets = known.bets + fresh.bets.mapValues { (id, bet) ->
            known.bets[id]?.takeIf { bet.result == null && it.points > bet.points } ?: bet
        }
        val before = known.poll
        val poll = fresh.poll?.let { p -> if (before?.id == p.id) p.copy(votes = max(before.votes, p.votes)) else p }
        return fresh.copy(balance = fresh.balance ?: known.balance, bets = bets, poll = poll)
    }

    private fun max(a: Map<String, Int>, b: Map<String, Int>): Map<String, Int> =
        (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }

    fun predicted(p: ViewerPart, eventId: String, outcomeId: String, points: Long): ViewerPart =
        p.spent(points).copy(bets = p.bets + (eventId to ViewerBet(outcomeId, (p.bets[eventId]?.points ?: 0) + points)))

    fun voted(p: ViewerPart, pollId: String, choiceId: String, points: Long): ViewerPart {
        val poll = pollOf(p, pollId)
        return p.spent(points).copy(poll = poll.copy(votes = poll.votes + (choiceId to (poll.votes[choiceId] ?: 0) + 1)))
    }

    fun gave(p: ViewerPart, goalId: String, points: Long): ViewerPart = p.spent(points).copy(
        goals = p.goals.map { if (it.id == goalId) it.copy(given = it.given + points, givenByViewer = it.givenByViewer + points) else it },
    )

    /** The viewer's side of the poll [pollId]; one Twitch's last answer didn't know yet has no vote of theirs. */
    fun pollOf(p: ViewerPart, pollId: String): ViewerPoll = p.poll?.takeIf { it.id == pollId } ?: ViewerPoll(pollId)

    private fun ViewerPart.spent(points: Long) = copy(balance = balance?.minus(points)?.coerceAtLeast(0))
}

/**
 * Taking part in what the watched channels run (predictions, polls, community goals, sharing a resub), for the single
 * stream's chat and the multi-view's alike: what the viewer has going per channel ID, read when something starts and
 * after each action. Nothing here spends points by itself: every call comes from a dialog the user confirmed.
 */
@HiltViewModel
class TakePartViewModel @Inject constructor(
    private val gql: ViewerGql,
    private val session: SessionStore,
    private val dismissed: DismissedBanners,
    private val unanswered: UnansweredRequests,
) : ViewModel(screenScope()) {
    private val known = MutableStateFlow<Map<String, ViewerPart>>(emptyMap())
    private val sharedResubs = MutableStateFlow<Set<String>>(emptySet())

    /** Channel ID -> what the viewer has going there; a channel not read (or without the twitch.tv login) is missing. */
    val parts: StateFlow<Map<String, ViewerPart>> = combine(known, sharedResubs, dismissed.version) { all, shared, _ ->
        all.mapValues { (_, p) -> if (p.resub?.let { it.id in shared || resubKey(it) in dismissed } == true) p.copy(resub = null) else p }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Reads under way or waiting, by channel ID (and prediction ID, for its result). */
    private val reads = HashMap<String, Job>()

    /** Needs the twitch.tv login, and isn't for the user's own channel (Twitch doesn't let them take part there). */
    private fun canTakePart(channelId: String): Boolean =
        channelId.isNotEmpty() && gql.hasLogin && session.account?.userId.let { it != null && it != channelId }

    /** Reads what the viewer has going in [channelId] again, [afterMs] from now; a read still waiting is replaced. */
    fun refresh(channelId: String, afterMs: Long = 0) {
        if (!canTakePart(channelId)) return
        reads.remove(channelId)?.cancel()
        reads[channelId] = viewModelScope.launch {
            delay(afterMs)
            read(channelId)
        }
    }

    /** A prediction ended: how it went for the viewer, as soon as Twitch says (it pays out a moment later). */
    fun refreshResult(channelId: String, eventId: String) {
        if (!canTakePart(channelId)) return
        // Apart from the other reads: one of those in between must not end the wait for the result.
        val key = "$channelId:$eventId"
        reads.remove(key)?.cancel()
        reads[key] = viewModelScope.launch {
            for (wait in RESULT_READS_MS) {
                delay(wait)
                read(channelId)
                val bet = known.value[channelId]?.let { it.bets[eventId] ?: return@launch }
                if (bet?.result != null) return@launch
            }
        }
    }

    private suspend fun read(channelId: String) {
        catching { gql.viewerPart(channelId) }
            .onSuccess { fresh -> if (fresh != null) known.update { it + (channelId to PartRules.merge(it[channelId], fresh)) } }
            .onFailure { DebugLog.warn(TAG, "Your predictions and votes aren't available: ${it.javaClass.simpleName}") }
    }

    /** Runs in this view model, so an answer isn't lost when the dialog goes (a turned phone). */
    private suspend fun act(channelId: String, what: String, request: suspend () -> TakePartResult, done: (ViewerPart) -> ViewerPart): TakePartResult =
        viewModelScope.async {
            val result = request()
            when (result) {
                TakePartResult.Done -> {
                    DebugLog.log(TAG, "$what: done")
                    known.update { it + (channelId to done(it[channelId] ?: ViewerPart())) }
                }
                // Not added to what is known: a read may have it already.
                TakePartResult.AlreadyDone -> DebugLog.log(TAG, "$what: went through before")
                TakePartResult.IntegrityRequired -> DebugLog.warn(TAG, "$what refused: Twitch asks for an integrity check")
                is TakePartResult.Refused -> DebugLog.warn(TAG, "$what refused: ${result.code}")
                is TakePartResult.Failed -> DebugLog.warn(TAG, "$what: no usable answer")
            }
            // Twitch's own word on it a moment later, whatever it answered.
            refresh(channelId, if (result == TakePartResult.AlreadyDone) 0 else REREAD_MS)
            result
        }.await()

    /** [act] for something that costs points: under the ID of the same request whose answer got lost, if there is one. */
    private suspend fun spend(
        channelId: String,
        what: String,
        /** What it is for: the same again must not be charged twice while its answer is out. */
        target: String,
        points: Long,
        id: String,
        request: suspend (id: String) -> TakePartResult,
        done: (ViewerPart) -> ViewerPart,
    ): TakePartResult {
        val key = "${session.account?.userId}:$target:$points"
        return act(channelId, what, {
            request(unanswered.idFor(key, id)).also { if (it.wentThrough || isRefusal(it)) unanswered.answered(key) }
        }, done)
    }

    suspend fun predict(channelId: String, eventId: String, outcomeId: String, points: Long, id: String): TakePartResult =
        spend(channelId, "Prediction", "$eventId:$outcomeId", points, id, { gql.predict(eventId, outcomeId, points, it) }) { PartRules.predicted(it, eventId, outcomeId, points) }

    suspend fun vote(channelId: String, pollId: String, choiceId: String, points: Long, id: String): TakePartResult {
        val me = session.account?.userId ?: return TakePartResult.Failed(AppTexts.get(R.string.line_not_signed_in))
        return spend(channelId, "Poll vote", "$pollId:$choiceId", points, id, { gql.voteInPoll(pollId, choiceId, me, points, it) }) { PartRules.voted(it, pollId, choiceId, points) }
    }

    suspend fun give(channelId: String, goal: CommunityGoal, points: Long, id: String): TakePartResult =
        spend(channelId, "Community goal", goal.id, points, id, { gql.giveToGoal(channelId, goal.id, points, it) }) { PartRules.gave(it, goal.id, points) }

    suspend fun shareResub(channelId: String, login: String, offer: ResubOffer, message: String, withStreak: Boolean): TakePartResult =
        act(channelId, "Resub share", { gql.shareResub(login, offer.token, message, withStreak) }) { it }
            .also { if (it == TakePartResult.Done) sharedResubs.update { ids -> ids + offer.id } }

    fun dismissResub(offer: ResubOffer) = dismissed.add(resubKey(offer))

    private fun resubKey(offer: ResubOffer) = "resub:" + offer.id

    private companion object {
        const val TAG = "part"
        const val REREAD_MS = 2_000L
        val RESULT_READS_MS = listOf(2_000L, 6_000L, 15_000L)
    }
}
