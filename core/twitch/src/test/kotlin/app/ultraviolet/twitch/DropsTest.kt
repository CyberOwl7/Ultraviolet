package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.DropClaimResult
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.live.DropEvent
import app.ultraviolet.twitch.live.DropEvents
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drops answers, shaped as open-source drop tools document them (not captured with a real account). */
class DropsTest {
    private fun data(json: String) = ViewerGql.parseResponse(json)

    private val inventory = """
        {"data":{"currentUser":{"id":"1","inventory":{
          "dropCampaignsInProgress":[{
            "id":"c1","name":"Winter Drops","status":"ACTIVE",
            "startAt":"2026-12-01T00:00:00Z","endAt":"2026-12-31T00:00:00Z",
            "accountLinkURL":"https://example.com/link",
            "game":{"id":"g1","displayName":"Some Game","boxArtURL":"https://img/box.jpg"},
            "self":{"isAccountConnected":true},
            "timeBasedDrops":[
              {"id":"d2","name":"Hat","requiredMinutesWatched":120,"startAt":"2026-12-01T00:00:00Z","endAt":"2026-12-31T00:00:00Z",
               "benefitEdges":[{"benefit":{"id":"b2","name":"Hat","imageAssetURL":"https://img/hat.png"}}],
               "self":{"currentMinutesWatched":30,"isClaimed":false,"dropInstanceID":null,"hasPreconditionsMet":true}},
              {"id":"d1","name":"Cape","requiredMinutesWatched":60,
               "benefitEdges":[{"benefit":{"id":"b1","name":"Cape","imageAssetURL":"https://img/cape.png"}}],
               "self":{"currentMinutesWatched":60,"isClaimed":false,"dropInstanceID":"1#c1#d1","hasPreconditionsMet":true}},
              {"id":"d0","name":"Badge","requiredMinutesWatched":15,
               "benefitEdges":[],
               "self":{"currentMinutesWatched":3,"isClaimed":true,"dropInstanceID":"1#c1#d0","hasPreconditionsMet":true}}
            ]}],
          "gameEventDrops":[
            {"id":"e1","name":"Old badge","imageURL":"https://img/old.png","lastAwardedAt":"2026-11-01T00:00:00Z"},
            {"id":"e2","name":"Newer","imageURL":null,"lastAwardedAt":"2026-12-02T00:00:00Z"}
          ]}}}}
    """.trimIndent()

    @Test fun `inventory campaigns, drops in order of minutes, claimable and earned`() {
        val inv = DropsGql.parseInventory(data(inventory))
        val c = inv.inProgress.single()
        assertEquals("Winter Drops", c.name)
        assertEquals("Some Game", c.gameName)
        assertEquals(true, c.accountLinked)
        assertEquals(listOf("d0", "d1", "d2"), c.drops.map { it.id })
        val badge = c.drops[0]
        assertTrue(badge.claimed)
        assertEquals(15, badge.currentMinutes) // claimed: done, whatever Twitch says
        assertEquals(1f, badge.fraction)
        val cape = c.drops[1]
        assertTrue(cape.claimable)
        assertEquals("https://img/cape.png", cape.imageUrl)
        val hat = c.drops[2]
        assertFalse(hat.claimable)
        assertEquals(0.25f, hat.fraction)
        assertEquals("d2", c.current?.id)
        assertEquals(listOf("d1"), inv.claimable.map { it.second.id })
        assertEquals(listOf("e2", "e1"), inv.earned.map { it.id })
        assertEquals("Hat", inv.drop("d2")?.second?.name)
    }

    @Test fun `an ID Twitch sends twice is kept once`() {
        val inv = DropsGql.parseInventory(
            data(
                """{"data":{"currentUser":{"inventory":{
                  "dropCampaignsInProgress":[
                    {"id":"c1","name":"First","timeBasedDrops":[
                      {"id":"d1","name":"Cape","requiredMinutesWatched":60},
                      {"id":"d1","name":"Cape again","requiredMinutesWatched":60}]},
                    {"id":"c1","name":"Second","timeBasedDrops":[]}],
                  "gameEventDrops":[
                    {"id":"e1","name":"Old","lastAwardedAt":"2026-11-01T00:00:00Z"},
                    {"id":"e1","name":"New","lastAwardedAt":"2026-12-02T00:00:00Z"}]}}}}""",
            ),
        )
        assertEquals("First", inv.inProgress.single().name)
        assertEquals("Cape", inv.inProgress.single().drops.single().name)
        assertEquals("New", inv.earned.single().name) // the newest award of it
        val dash = DropsGql.parseDashboard(
            data("""{"data":{"currentUser":{"dropCampaigns":[{"id":"c2","name":"Spring"},{"id":"c2","name":"Spring twice"}]}}}"""),
        )
        assertEquals("Spring", dash.single().name)
    }

    @Test fun `dashboard campaigns and the current session`() {
        val dash = DropsGql.parseDashboard(
            data("""{"data":{"currentUser":{"dropCampaigns":[{"id":"c2","name":"Spring","status":"UPCOMING","game":{"id":"g2","name":"Other"}},{"id":"c3","name":"Now","status":"ACTIVE","game":{"id":"g3","displayName":"Third"}}]}}}"""),
        )
        assertEquals(listOf("c2", "c3"), dash.map { it.id })
        assertEquals("Other", dash[0].gameName)
        assertFalse(dash[0].active)
        assertTrue(dash[1].active)

        val s = DropsGql.parseSession(data("""{"data":{"currentUser":{"dropCurrentSession":{"dropID":"d2","currentMinutesWatched":31,"requiredMinutesWatched":120,"channel":{"id":"42"}}}}}"""))
        assertEquals("d2", s?.dropId)
        assertEquals(31, s?.currentMinutes)
        assertEquals("42", s?.channelId)
        assertNull(DropsGql.parseSession(data("""{"data":{"currentUser":{"dropCurrentSession":null}}}""")))
    }

    @Test fun `claim answers`() {
        assertEquals(DropClaimResult.Claimed, DropsGql.parseClaim(data("""{"data":{"claimDropRewards":{"status":"ELIGIBLE_FOR_ALL"}}}""")))
        assertEquals(DropClaimResult.AlreadyClaimed, DropsGql.parseClaim(data("""{"data":{"claimDropRewards":{"status":"DROP_INSTANCE_ALREADY_CLAIMED"}}}""")))
        assertTrue(DropsGql.parseClaim(data("""{"data":{"claimDropRewards":{"status":"DROP_EXPIRED"}}}""")) is DropClaimResult.Failed)
        assertTrue(DropsGql.parseClaim(data("""{"data":{"claimDropRewards":null}}""")) is DropClaimResult.Failed)
    }

    @Test fun `errors only is a refusal`() {
        val e = runCatching { data("""{"errors":[{"message":"failed integrity check"}],"data":{"claimDropRewards":null}}""") }.exceptionOrNull()
        assertTrue(e is TwitchApiException)
        assertTrue(ViewerGql.isIntegrity(e!!.message.orEmpty()))
    }

    @Test fun `hermes drop events`() {
        fun payload(json: String) = TwitchJson.parseToJsonElement(json).jsonObject
        assertEquals("user-drop-events.7", DropEvents.topic("7"))
        assertEquals(
            DropEvent.Progress("d2", "42", 31, 120),
            DropEvents.parse("drop-progress", payload("""{"type":"drop-progress","data":{"drop_id":"d2","channel_id":"42","current_progress_min":31,"required_progress_min":120}}""")),
        )
        assertEquals(
            DropEvent.Claimable("d2", null, "1#c1#d2"),
            DropEvents.parse("drop-claim", payload("""{"type":"drop-claim","data":{"drop_id":"d2","drop_instance_id":"1#c1#d2"}}""")),
        )
        assertNull(DropEvents.parse("drop-claim", payload("""{"type":"drop-claim","data":{"drop_id":"d2"}}""")))
        assertNull(DropEvents.parse("something-else", payload("""{"data":{"drop_id":"d2"}}""")))
    }
}
