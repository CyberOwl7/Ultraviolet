package app.ultraviolet.twitch.check

import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.GqlFollows
import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.publicapi.IdentityBadge
import app.ultraviolet.twitch.publicapi.ViewerGql
import okhttp3.OkHttpClient

/**
 * What the app can change on Twitch through the website's API, for the Twitch check to rehearse ([DryRun]). A new
 * mutation gets a line here. Besides the rehearsal's own safety, everything asked for is something that can't be: a
 * channel, reward or message with the ID 0, a badge or colour there is none of, an empty Shout. (Changes without any
 * input, which couldn't be given such a thing, are left out: taking off a badge, marking Shouts as seen.)
 */
enum class AccountChange(private vararg val sends: suspend (ViewerGql, OkHttpClient, () -> String?) -> Unit) {
    Follow(
        { _, http, token -> GqlFollows(http, token).follow(NOBODY) },
        { _, http, token -> GqlFollows(http, token).unfollow(NOBODY) },
    ),
    ClaimBonus({ viewer, _, _ -> viewer.claim(NOBODY, NOTHING) }),
    Redeem({ viewer, _, _ -> viewer.redeem(NOBODY, ChannelPoints.Reward(NOTHING, title = "-", cost = 0, color = ""), text = "-") }),
    PowerUps(
        *ChannelPoints.POINTS_POWER_UP_TYPES.map<String, suspend (ViewerGql, OkHttpClient, () -> String?) -> Unit> { type ->
            { viewer, _, _ -> viewer.redeemPowerUp(NOBODY, ChannelPoints.PowerUp(type, cost = 0, color = ""), text = "-", emoteId = NOBODY) }
        }.toTypedArray(),
    ),
    ShareStreak({ viewer, _, _ -> viewer.shareStreak(NOBODY, NOTHING, "-") }),
    ShareResub({ viewer, _, _ -> viewer.shareResub(channelLogin = "-", token = NOTHING, message = "", withStreak = false) }),
    Predict({ viewer, _, _ -> viewer.predict(NOTHING, NOTHING, points = 0, id = NOTHING) }),
    Vote({ viewer, _, _ -> viewer.voteInPoll(NOTHING, NOTHING, NOBODY, points = 0, id = NOTHING) }),
    GiveToGoal({ viewer, _, _ -> viewer.giveToGoal(NOBODY, NOTHING, points = 0, id = NOTHING) }),
    Raid(
        { viewer, _, _ -> viewer.joinRaid(NOTHING) },
        { viewer, _, _ -> viewer.leaveRaid(NOTHING) },
    ),
    Bits(
        { viewer, _, _ -> viewer.sendCheer(NOBODY, bits = 0, message = "-") },
        { viewer, _, _ -> viewer.gigantifyEmote(NOBODY, bitsCost = 0, emoteId = NOBODY, emoteToken = "-", message = "-") },
    ),
    ExtensionBits(
        { viewer, _, _ -> viewer.offerInExtension(NOBODY, extensionClientId = "-", sku = "-") },
        { viewer, _, _ -> viewer.useBitsInExtension(NOTHING) },
    ),
    ExtensionIdentity({ viewer, _, _ -> viewer.linkExtension(NOBODY, extensionClientId = "-", extensionToken = "-", show = false) }),
    ClaimDrop({ _, http, token -> DropsGql(http, token).claim(NOTHING) }),
    ChatIdentity(
        { viewer, _, _ -> viewer.selectGlobalBadge(NO_BADGE) },
        { viewer, _, _ -> viewer.selectChannelBadge(NOBODY, NO_BADGE) },
        { viewer, _, _ -> viewer.selectChannelBadge(NOBODY, null) },
        { viewer, _, _ -> viewer.updateChatColor("-") },
    ),
    VideoViewed({ viewer, _, _ -> viewer.videoViewed(NOBODY, NOBODY, positionSeconds = 0) }),
    DeleteMessage({ viewer, _, _ -> viewer.deleteMessage(NOBODY, NOTHING) }),
    ReadShouts(
        { _, http, token -> GqlShouts(http, token).markRead(NOTHING) },
        { _, http, token -> GqlShouts(http, token).deleteReceived(NOTHING) },
        { _, http, token -> GqlShouts(http, token).claimBonus(NOTHING) },
        { _, http, token -> GqlShouts(http, token).react(NOTHING, NOBODY, "LIKE", on = true) },
        { _, http, token -> GqlShouts(http, token).react(NOTHING, NOBODY, "LIKE", on = false) },
    ),
    SendShouts(
        { _, http, token -> GqlShouts(http, token).sendShout("NEW_FOLLOWERS", text = "", clipSlug = NOTHING) },
        { _, http, token -> GqlShouts(http, token).deleteSent(NOTHING) },
    ),
    ;

    /** Rehearses it with the website login's [webToken]: null when Twitch still takes all of its requests, else what is wrong. */
    suspend fun rehearse(http: OkHttpClient, webToken: String): Trouble? = sends.firstNotNullOfOrNull { send ->
        DryRun(http).of { harmless -> send(ViewerGql(harmless, { webToken }), harmless) { webToken } }
    }
}

/** A user and channel ID nobody has. */
private const val NOBODY = "0"
private const val NOTHING = "00000000-0000-0000-0000-000000000000"
private val NO_BADGE = IdentityBadge("uv-check", "0", title = "", imageUrl = null)
