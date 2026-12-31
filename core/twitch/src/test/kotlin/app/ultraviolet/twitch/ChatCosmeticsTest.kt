package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.PaintFunction
import app.ultraviolet.twitch.emotes.PaintGradient
import app.ultraviolet.twitch.emotes.PaintStop
import app.ultraviolet.twitch.emotes.SevenTvCosmeticStore
import app.ultraviolet.twitch.emotes.SevenTvCosmetics
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.emotes.StvBadge
import app.ultraviolet.twitch.emotes.StvPaint
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 7TV paints and badges (captured EventAPI dispatches) and their geometry (chat-cosmetics). */
class ChatCosmeticsTest {
    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/live/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")

    private fun dispatch(name: String): List<SevenTvEvent> =
        SevenTvEventApi.parseDispatch(TwitchJson.parseToJsonElement(fixture(name)).jsonObject["d"] as JsonObject)

    private fun cosmetic(name: String) = (dispatch(name).single() as SevenTvEvent.CosmeticCreated).cosmetic

    @Test fun `colours are RGBA turned ARGB`() {
        // -16776961 = 0xFF0000FF: opaque red. 255 = 0x000000FF: opaque black. 1330597887 = 0x4F4F4FFF.
        assertEquals(0xFFFF0000.toInt(), SevenTvCosmetics.argb(-16776961))
        assertEquals(0xFF000000.toInt(), SevenTvCosmetics.argb(255))
        assertEquals(0xFF4F4F4F.toInt(), SevenTvCosmetics.argb(1330597887))
        assertEquals(0x00FFFFFF, SevenTvCosmetics.argb(-256)) // 0xFFFFFF00: white, fully transparent
    }

    @Test fun `captured paints and badge parse`() {
        val linear = cosmetic("stv-cosmetic-paint-linear.json") as StvPaint
        assertEquals("Haunting", linear.name)
        assertEquals(PaintFunction.LinearGradient, linear.function)
        assertEquals(listOf(0f, 0.35f, 0.48f, 0.74f), linear.stops.map { it.at })
        assertEquals(0xFFFF0000.toInt(), linear.stops[2].color)
        assertEquals(1, linear.shadows.size)
        assertEquals(4.1f, linear.shadows[0].radius)
        assertNull(linear.color)

        val repeating = cosmetic("stv-cosmetic-paint-repeating.json") as StvPaint
        assertTrue(repeating.repeat)
        assertEquals(135f, repeating.angle)

        val radial = cosmetic("stv-cosmetic-paint-radial.json") as StvPaint
        assertEquals(PaintFunction.RadialGradient, radial.function)
        assertEquals("ellipse", radial.shape)
        assertEquals(2, radial.shadows.size)

        val image = cosmetic("stv-cosmetic-paint-url.json") as StvPaint
        assertEquals(PaintFunction.Url, image.function)
        assertTrue(image.imageUrl!!.startsWith("https://cdn.7tv.app/paint/"))
        assertTrue(image.stops.isEmpty())

        val badge = cosmetic("stv-cosmetic-badge.json") as StvBadge
        assertEquals("XDX badge", badge.tooltip)
        assertEquals("https://cdn.7tv.app/badge/01KYQHQ7FVRR3X4S0F2KG74207/3x.webp", badge.url(3))
        assertEquals(4, badge.urls.size)

        val entitlement = dispatch("stv-entitlement-badge.json").single() as SevenTvEvent.Entitlement
        assertEquals(SevenTvEvent.Entitlement(true, "BADGE", badge.id, "12345678"), entitlement)
    }

    @Test fun `unknown or broken cosmetics are skipped`() {
        fun parse(json: String) = SevenTvCosmetics.parse(TwitchJson.parseToJsonElement(json).jsonObject)
        assertNull(parse("""{"id":"x","kind":"AVATAR","data":{}}"""))
        assertNull(parse("""{"id":"x","kind":"PAINT","data":{"function":"URL","image_url":"http://insecure/x.webp","stops":[]}}"""))
        assertNull(parse("""{"id":"x","kind":"PAINT","data":{"function":"LINEAR_GRADIENT","stops":[]}}"""))
        assertNull(parse("""{"id":"x","kind":"BADGE","data":{"host":{"url":"//cdn.7tv.app/badge/x","files":[]}}}"""))
        // The multi-layer form: the first layer is drawn.
        val layered = parse(
            """{"id":"p","kind":"PAINT","data":{"name":"L","function":"URL","gradients":[{"function":"RADIAL_GRADIENT","shape":"circle",
            "repeat":false,"angle":0,"stops":[{"at":0,"color":255},{"at":1,"color":-1}]}],"shadows":[]}}""",
        ) as StvPaint
        assertEquals(PaintFunction.RadialGradient, layered.function)
    }

    @Test fun `store links users and cosmetics in any order, bounded`() {
        val store = SevenTvCosmeticStore(maxUsers = 2)
        val paint = cosmetic("stv-cosmetic-paint-linear.json")
        // Entitlement first: known once the cosmetic arrives, and that reports the user as changed.
        assertEquals(setOf("u1"), store.apply(SevenTvEvent.Entitlement(true, "PAINT", paint.id, "u1")))
        assertNull(store.paintOf("u1"))
        assertEquals(setOf("u1"), store.apply(SevenTvEvent.CosmeticCreated(paint)))
        assertEquals(paint, store.paintOf("u1"))
        // Deleting another paint leaves this one; deleting this one removes it.
        assertEquals(emptySet<String>(), store.apply(SevenTvEvent.Entitlement(false, "PAINT", "other", "u1")))
        assertEquals(setOf("u1"), store.apply(SevenTvEvent.Entitlement(false, "PAINT", paint.id, "u1")))
        assertNull(store.paintOf("u1"))
        // Emote sets aren't the store's business.
        assertEquals(emptySet<String>(), store.apply(SevenTvEvent.Entitlement(true, "EMOTE_SET", "set", "u1")))
        // Least recently used users go.
        val badge = cosmetic("stv-cosmetic-badge.json")
        store.apply(SevenTvEvent.CosmeticCreated(badge))
        listOf("a", "b", "c").forEach { store.apply(SevenTvEvent.Entitlement(true, "BADGE", badge.id, it)) }
        assertNull(store.badgeOf("a"))
        assertEquals(badge, store.badgeOf("c"))
        assertEquals(badge, store.badgeOf("b"))
        store.clear()
        assertNull(store.badgeOf("c"))
    }

    private fun close(expected: Float, actual: Float) = assertTrue("$expected vs $actual", abs(expected - actual) < 0.01f)

    @Test fun `gradients follow CSS geometry`() {
        val stops = listOf(PaintStop(0f, 1), PaintStop(1f, 2))
        // 90deg = to the right: across the width, through the middle.
        val right = PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, angle = 90f, stops = stops), 100f, 20f) as PaintGradient.Linear
        close(0f, right.x0); close(10f, right.y0); close(100f, right.x1); close(10f, right.y1)
        // 0deg = to the top: bottom to top.
        val up = PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, angle = 0f, stops = stops), 100f, 20f) as PaintGradient.Linear
        close(50f, up.x0); close(20f, up.y0); close(50f, up.x1); close(0f, up.y1)
        // 135deg on a square: corner to corner (line length w·sin + h·cos).
        val diag = PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, angle = 135f, stops = stops), 10f, 10f) as PaintGradient.Linear
        close(0f, diag.x0); close(0f, diag.y0); close(10f, diag.x1); close(10f, diag.y1)
        // Repeating: one period between the first and the last stop, tiled.
        val rep = StvPaint("p", "", PaintFunction.LinearGradient, angle = 90f, repeat = true, stops = listOf(PaintStop(0.2f, 1), PaintStop(0.4f, 2)))
        val tiled = PaintGradient.of(rep, 100f, 10f) as PaintGradient.Linear
        assertTrue(tiled.repeat)
        close(20f, tiled.x0); close(40f, tiled.x1)
        assertEquals(listOf(0f, 1f), tiled.positions)
        // Out-of-order stops are moved up like CSS does; a single stop is a solid colour.
        val messy = PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, stops = listOf(PaintStop(0.5f, 1), PaintStop(0.2f, 2))), 10f, 10f)!!
        assertEquals(listOf(0.5f, 0.5f), messy.positions)
        assertEquals(2, PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, stops = listOf(PaintStop(0.3f, 7))), 10f, 10f)!!.colors.size)
        assertNull(PaintGradient.of(StvPaint("p", "", PaintFunction.Url, imageUrl = "https://x", stops = stops), 10f, 10f))
        assertNull(PaintGradient.of(StvPaint("p", "", PaintFunction.LinearGradient, stops = stops), 0f, 10f))
    }

    @Test fun `radial gradients reach the farthest corner and repeat outwards`() {
        val stops = listOf(PaintStop(0f, 0xFF000000.toInt()), PaintStop(0.5f, 0xFFFFFFFF.toInt()))
        val circle = PaintGradient.of(StvPaint("p", "", PaintFunction.RadialGradient, stops = stops), 60f, 80f) as PaintGradient.Radial
        close(30f, circle.cx); close(40f, circle.cy); close(50f, circle.radius); close(1f, circle.scaleY)
        val ellipse = PaintGradient.of(StvPaint("p", "", PaintFunction.RadialGradient, shape = "ellipse", stops = stops), 100f, 20f) as PaintGradient.Radial
        close(70.71f, ellipse.radius); close(0.2f, ellipse.scaleY)
        // Solar Flare as captured: repeating 0.72..0.95, written out over 0..1 with colours interpolated at the ends.
        val flare = cosmetic("stv-cosmetic-paint-radial.json") as StvPaint
        val g = PaintGradient.of(flare, 100f, 20f) as PaintGradient.Radial
        assertEquals(0f, g.positions.first())
        assertEquals(1f, g.positions.last())
        assertTrue(g.positions.zipWithNext().all { (a, b) -> a <= b })
        assertTrue(g.positions.size > flare.stops.size * 3) // several periods
        assertEquals(g.colors.size, g.positions.size)
        // Interpolation halfway between black and white.
        assertEquals(0xFF7F7F7F.toInt(), PaintGradient.colorAt(stops, 0.25f))
    }
}
