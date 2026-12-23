package app.ultraviolet.twitch.moderation

/** A timeout ([seconds]) or ban (null) that [moderatorId] gave from this app, and can still take back. */
data class Punishment(
    val channelId: String,
    val moderatorId: String,
    val userId: String,
    val name: String,
    val seconds: Int?,
    val atMillis: Long,
) {
    /** A timeout that is over needs no undo. */
    fun lastsAt(now: Long): Boolean = seconds == null || now < atMillis + seconds * 1000L

    companion object {
        /** How many are kept. A ban wave can be hundreds: the newest stay. */
        const val KEPT = 200
    }
}

/** This list, newest first, with [new] on top. A user's earlier one in the same channel is replaced: Twitch keeps only the last. */
fun List<Punishment>.with(new: Punishment): List<Punishment> =
    (listOf(new) + without(new.channelId, new.userId).filter { it.lastsAt(new.atMillis) }).take(Punishment.KEPT)

/** This list once [userId] may chat again in [channelId]. */
fun List<Punishment>.without(channelId: String, userId: String): List<Punishment> =
    filterNot { it.channelId == channelId && it.userId == userId }
