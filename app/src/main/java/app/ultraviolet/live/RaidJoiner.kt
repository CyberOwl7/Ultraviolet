package app.ultraviolet.live

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells Twitch that the viewer goes along with a raid (the website's "join"), so it counts them among the raiders:
 * opening the raided channel alone doesn't. Only for raids the user really follows (Go now, or Follow raids), only
 * before the raid went, and once per raid; one waved off afterwards is left again. Needs the twitch.tv login; without
 * it nothing is sent.
 */
@Singleton
class RaidJoiner internal constructor(
    private val scope: CoroutineScope,
    private val myId: () -> String?,
    private val join: suspend (raidId: String) -> TakePartResult,
    private val leave: suspend (raidId: String) -> TakePartResult,
) {
    @Inject constructor(@AppScope scope: CoroutineScope, session: SessionStore, gql: ViewerGql) : this(
        scope,
        myId = { session.account?.userId?.takeIf { gql.hasLogin } },
        join = gql::joinRaid,
        leave = gql::leaveRaid,
    )

    /** Raid ID -> its join, under way or done. */
    private val joins = ConcurrentHashMap<String, Job>()

    /** In the app's scope: following the raid closes the screen that asked. */
    fun goAlong(raid: Raid) {
        val me = myId() ?: return
        // Their own raid: the broadcaster doesn't join it.
        if (raid.id.isEmpty() || raid.sourceId == me) return
        joins.computeIfAbsent(raid.id) { scope.launch { send(raid.id, join, "joined") } }
    }

    /** The user waved the raid off: not counted with it any more, if they were. */
    fun stayBehind(raid: Raid) {
        val before = joins.remove(raid.id) ?: return
        scope.launch {
            before.join()
            send(raid.id, leave, "left")
        }
    }

    private suspend fun send(raidId: String, request: suspend (String) -> TakePartResult, what: String) {
        var result = request(raidId)
        if (result is TakePartResult.Failed) {
            delay(RETRY_MS)
            result = request(raidId)
        }
        when (result) {
            TakePartResult.Done, TakePartResult.AlreadyDone -> DebugLog.log(TAG, "Raid $what")
            TakePartResult.IntegrityRequired -> DebugLog.warn(TAG, "Raid not $what: Twitch asks for an integrity check")
            is TakePartResult.Refused -> DebugLog.warn(TAG, "Raid not $what: ${result.code}")
            is TakePartResult.Failed -> DebugLog.warn(TAG, "Raid not $what: no answer")
        }
    }

    private companion object {
        const val TAG = "live"
        const val RETRY_MS = 2_000L
    }
}
