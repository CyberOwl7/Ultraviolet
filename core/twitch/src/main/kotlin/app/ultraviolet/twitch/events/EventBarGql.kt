package app.ultraviolet.twitch.events

import app.ultraviolet.twitch.check.readOnly
import app.ultraviolet.twitch.gqlData
import app.ultraviolet.twitch.gqlQuery
import app.ultraviolet.twitch.parsing
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.postGql
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * Asks Twitch the questions that come with the event book ([EventBar.Source]). They were not written with the app, so they go
 * out without any login, over a client that refuses everything but reading ([readOnly]).
 */
class EventBarGql(
    http: OkHttpClient,
    private val gqlUrl: String = "https://gql.twitch.tv/gql",
    private val clientId: String = PlaybackResolver.WEB_PLAYER_CLIENT_ID,
) {
    private val http = http.readOnly()

    /** The bar's values in [channelId], or null when it isn't to be shown there. Throws when Twitch refuses the question. */
    suspend fun read(source: EventBar.Source, channelId: String): Map<String, String>? {
        val text = http.postGql(gqlUrl, clientId, gqlQuery(source.query) { put("id", channelId) })
        return parsing { source.read(gqlData(text)) }
    }
}
