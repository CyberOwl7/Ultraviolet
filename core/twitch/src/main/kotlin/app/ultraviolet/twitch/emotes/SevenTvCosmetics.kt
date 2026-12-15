package app.ultraviolet.twitch.emotes

import app.ultraviolet.twitch.live.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 7TV cosmetics: a badge shown after a user's Twitch badges, or a "paint" drawn over their name. Sent by the
 * EventAPI as `cosmetic.create` (the definition, once per connection) and `entitlement.create` / `.delete` (who has
 * it), for the people chatting in a subscribed channel. Shapes as captured from `wss://events.7tv.io/v3` on
 * 2026-11-26 (fixtures `live/stv-cosmetic-*.json`) and drawn as 7TV's own extension draws them (CSS: see
 * [PaintGradient]).
 */
sealed interface StvCosmetic {
    val id: String
}

/** A 7TV badge. [urls] are the image files from small to large (1x = 18 px, up to 4x = 72 px). */
data class StvBadge(override val id: String, val name: String, val tooltip: String, val urls: List<String>) : StvCosmetic {
    /** The file for a scale of 1..4 (the largest there is when that one is missing). */
    fun url(scale: Int): String? = urls.getOrNull(scale.coerceIn(1, 4) - 1) ?: urls.lastOrNull()
}

/** How a paint fills the name. */
enum class PaintFunction { LinearGradient, RadialGradient, Url }

/** One colour stop: [at] 0..1 along the gradient, [color] as ARGB (converted from 7TV's RGBA). */
data class PaintStop(val at: Float, val color: Int)

/** A CSS `drop-shadow(x y radius color)` in CSS pixels; [color] ARGB. */
data class PaintShadow(val x: Float, val y: Float, val radius: Float, val color: Int)

/**
 * A 7TV name paint: a CSS `linear-gradient(<angle>deg, stops)` / `radial-gradient(<shape>, stops)` (with
 * `repeating-` when [repeat]) or an image ([imageUrl]) stretched over the name, plus drop shadows.
 */
data class StvPaint(
    override val id: String,
    val name: String,
    val function: PaintFunction,
    val angle: Float = 0f,
    val repeat: Boolean = false,
    /** "circle" or "ellipse" (radial only). */
    val shape: String = "circle",
    val imageUrl: String? = null,
    val stops: List<PaintStop> = emptyList(),
    val shadows: List<PaintShadow> = emptyList(),
    /** A solid text colour some paints set (ARGB), else null. */
    val color: Int? = null,
) : StvCosmetic

object SevenTvCosmetics {
    /** 7TV colours are RGBA in a signed 32-bit integer (`0xRRGGBBAA`); Android wants ARGB. */
    fun argb(rgba: Long): Int {
        val v = rgba.toInt()
        return (v ushr 8) or (v shl 24)
    }

    /**
     * A `cosmetic.create` body's `object` (`{id, kind: "PAINT"|"BADGE", data}`). Paints in the newer multi-layer
     * form (`data.gradients` non-empty) are drawn from their first layer, which has the same fields (as 7TV's
     * extension reads it; only the single-layer form was seen live). Null for anything else or unusable.
     */
    fun parse(obj: JsonObject): StvCosmetic? {
        val data = obj["data"] as? JsonObject ?: return null
        val id = obj.str("id") ?: data.str("id") ?: return null
        return when (obj.str("kind")) {
            "BADGE" -> badge(id, data)
            "PAINT" -> paint(id, data)
            else -> null
        }
    }

    private fun badge(id: String, data: JsonObject): StvBadge? {
        val host = data["host"] as? JsonObject ?: return null
        val base = host.str("url")?.let { if (it.startsWith("//")) "https:$it" else it }?.trimEnd('/') ?: return null
        if (!base.startsWith("https://")) return null
        val names = (host["files"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        val urls = (1..4).map { "${it}x.webp" }.filter { it in names }.map { "$base/$it" }
            .ifEmpty { names.map { "$base/$it" } }
        if (urls.isEmpty()) return null
        return StvBadge(id, data.str("name").orEmpty(), data.str("tooltip") ?: data.str("name").orEmpty(), urls)
    }

    private fun paint(id: String, data: JsonObject): StvPaint? {
        val layer = (data["gradients"] as? JsonArray)?.firstOrNull() as? JsonObject ?: data
        val function = when (layer.str("function")) {
            "LINEAR_GRADIENT" -> PaintFunction.LinearGradient
            "RADIAL_GRADIENT" -> PaintFunction.RadialGradient
            "URL" -> PaintFunction.Url
            else -> return null
        }
        val stops = (layer["stops"] as? JsonArray).orEmpty().mapNotNull { s ->
            val o = s as? JsonObject ?: return@mapNotNull null
            val at = o.num("at") ?: return@mapNotNull null
            val color = o.long("color") ?: return@mapNotNull null
            PaintStop(at.toFloat(), argb(color))
        }
        val image = layer.str("image_url")?.takeIf { it.startsWith("https://") }
        if (function == PaintFunction.Url && image == null) return null
        if (function != PaintFunction.Url && stops.isEmpty()) return null
        val shadows = (data["shadows"] as? JsonArray).orEmpty().mapNotNull { s ->
            val o = s as? JsonObject ?: return@mapNotNull null
            val color = o.long("color") ?: return@mapNotNull null
            PaintShadow(o.num("x_offset")?.toFloat() ?: 0f, o.num("y_offset")?.toFloat() ?: 0f, o.num("radius")?.toFloat() ?: 0f, argb(color))
        }
        return StvPaint(
            id = id,
            name = data.str("name").orEmpty(),
            function = function,
            angle = layer.num("angle")?.toFloat() ?: 0f,
            repeat = (layer["repeat"] as? JsonPrimitive)?.booleanOrNull ?: false,
            shape = layer.str("shape") ?: "circle",
            imageUrl = image,
            stops = stops,
            shadows = shadows,
            color = data.long("color")?.let(::argb),
        )
    }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
}

/**
 * Who has which 7TV paint and badge, and what those look like: bounded (least recently used users and cosmetics
 * are forgotten) and thread-safe. Entitlements may come before their cosmetic; they are looked up when asked.
 */
class SevenTvCosmeticStore(private val maxUsers: Int = 3_000, private val maxCosmetics: Int = 1_500) {
    private data class Owned(val paintId: String? = null, val badgeId: String? = null)

    private val lock = Any()
    private val cosmetics = object : LinkedHashMap<String, StvCosmetic>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StvCosmetic>?) = size > maxCosmetics
    }
    private val users = object : LinkedHashMap<String, Owned>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Owned>?) = size > maxUsers
    }

    /** Takes a cosmetic or an entitlement; returns the Twitch user IDs whose look changed (empty: nobody's). */
    fun apply(event: SevenTvEvent): Set<String> = synchronized(lock) {
        when (event) {
            is SevenTvEvent.CosmeticCreated -> {
                cosmetics[event.cosmetic.id] = event.cosmetic
                users.entries.filter { (_, o) -> o.paintId == event.cosmetic.id || o.badgeId == event.cosmetic.id }.mapTo(HashSet()) { it.key }
            }
            is SevenTvEvent.Entitlement -> {
                val now = users[event.twitchUserId] ?: Owned()
                val next = when (event.kind) {
                    "PAINT" -> if (event.granted) now.copy(paintId = event.refId) else if (now.paintId == event.refId) now.copy(paintId = null) else now
                    "BADGE" -> if (event.granted) now.copy(badgeId = event.refId) else if (now.badgeId == event.refId) now.copy(badgeId = null) else now
                    else -> return emptySet()
                }
                if (next == now) return emptySet()
                if (next == Owned()) users.remove(event.twitchUserId) else users[event.twitchUserId] = next
                setOf(event.twitchUserId)
            }
            else -> emptySet()
        }
    }

    fun paintOf(twitchUserId: String): StvPaint? = synchronized(lock) {
        users[twitchUserId]?.paintId?.let { cosmetics[it] as? StvPaint }
    }

    fun badgeOf(twitchUserId: String): StvBadge? = synchronized(lock) {
        users[twitchUserId]?.badgeId?.let { cosmetics[it] as? StvBadge }
    }

    fun badge(id: String): StvBadge? = synchronized(lock) { cosmetics[id] as? StvBadge }

    val userCount: Int get() = synchronized(lock) { users.size }

    fun clear() = synchronized(lock) {
        cosmetics.clear()
        users.clear()
    }
}

/**
 * The geometry of a gradient paint over a [width] × [height] box (the name), as CSS draws it, for Android's
 * `LinearGradient` / `RadialGradient`. Coordinates are relative to the box's top left.
 */
sealed interface PaintGradient {
    val colors: List<Int>
    val positions: List<Float>

    /** From ([x0], [y0]) to ([x1], [y1]); [repeat] = tile the stops (Shader.TileMode.REPEAT), else clamp. */
    data class Linear(
        val x0: Float, val y0: Float, val x1: Float, val y1: Float,
        override val colors: List<Int>, override val positions: List<Float>, val repeat: Boolean,
    ) : PaintGradient

    /** Around ([cx], [cy]) out to [radius]; drawn with the y axis scaled by [scaleY] around the centre (ellipse). */
    data class Radial(
        val cx: Float, val cy: Float, val radius: Float, val scaleY: Float,
        override val colors: List<Int>, override val positions: List<Float>,
    ) : PaintGradient

    companion object {
        private const val MAX_PERIODS = 64

        /**
         * CSS semantics: `linear-gradient(Adeg, …)` runs along a line through the centre at A degrees clockwise from
         * "up", as long as `|w·sin A| + |h·cos A|`; `radial-gradient(circle|ellipse, …)` is centred and reaches the
         * farthest corner. With `repeating-`, the stops between the first and the last repeat in both directions.
         * Null for an image paint or a box without area.
         */
        fun of(paint: StvPaint, width: Float, height: Float): PaintGradient? {
            if (width <= 0f || height <= 0f || paint.stops.isEmpty()) return null
            val stops = sanitize(paint.stops)
            return when (paint.function) {
                PaintFunction.LinearGradient -> linear(paint, stops, width, height)
                PaintFunction.RadialGradient -> radial(paint, stops, width, height)
                PaintFunction.Url -> null
            }
        }

        private fun linear(paint: StvPaint, stops: List<PaintStop>, w: Float, h: Float): Linear {
            val a = Math.toRadians(paint.angle.toDouble())
            val dx = sin(a).toFloat()
            val dy = -cos(a).toFloat()
            val length = abs(w * dx) + abs(h * dy)
            val sx = w / 2 - dx * length / 2
            val sy = h / 2 - dy * length / 2
            val first = stops.first().at
            val last = stops.last().at
            if (paint.repeat && last - first > 0.001f) {
                // One period from the first stop to the last, tiled.
                return Linear(
                    sx + dx * length * first, sy + dy * length * first, sx + dx * length * last, sy + dy * length * last,
                    stops.map { it.color }, stops.map { (it.at - first) / (last - first) }, repeat = true,
                )
            }
            return Linear(sx, sy, sx + dx * length, sy + dy * length, stops.map { it.color }, stops.map { it.at.coerceIn(0f, 1f) }, repeat = false)
        }

        private fun radial(paint: StvPaint, stops: List<PaintStop>, w: Float, h: Float): Radial {
            val ellipse = paint.shape == "ellipse"
            // farthest-corner: a circle through the corners; an ellipse with the box's proportions through them.
            val radius = if (ellipse) w / 2 * SQRT2 else sqrt(w * w / 4 + h * h / 4)
            val scaleY = if (ellipse) h / w else 1f
            val first = stops.first().at
            val last = stops.last().at
            val period = last - first
            val unrolled = if (paint.repeat && period > 1f / MAX_PERIODS) unroll(stops, first, period) else stops
            return Radial(w / 2, h / 2, radius, scaleY, unrolled.map { it.color }, unrolled.map { it.at })
        }

        /** The repeating pattern written out over 0..1, with the colours at 0 and 1 interpolated. */
        private fun unroll(stops: List<PaintStop>, first: Float, period: Float): List<PaintStop> {
            val all = mutableListOf<PaintStop>()
            val from = floor((0f - first) / period).toInt() - 1
            val to = ceil((1f - first) / period).toInt() + 1
            for (k in from..to) stops.forEach { all += PaintStop(it.at + k * period, it.color) }
            val inside = all.filter { it.at in 0f..1f }
            return listOf(PaintStop(0f, colorAt(all, 0f))) + inside + PaintStop(1f, colorAt(all, 1f))
        }

        /** The colour at [t] between sorted stops (straight ARGB interpolation). */
        internal fun colorAt(stops: List<PaintStop>, t: Float): Int {
            if (t <= stops.first().at) return stops.first().color
            if (t >= stops.last().at) return stops.last().color
            val i = stops.indexOfLast { it.at <= t }
            val a = stops[i]
            val b = stops[i + 1]
            val f = if (b.at - a.at < 1e-6f) 1f else (t - a.at) / (b.at - a.at)
            fun ch(c: Int, shift: Int) = (c ushr shift) and 0xFF
            fun mix(shift: Int) = (ch(a.color, shift) + (ch(b.color, shift) - ch(a.color, shift)) * f).toInt().coerceIn(0, 255) shl shift
            return mix(24) or mix(16) or mix(8) or mix(0)
        }

        /** At least two stops, positions never going backwards (CSS moves a smaller one up to the previous). */
        private fun sanitize(stops: List<PaintStop>): List<PaintStop> {
            var max = Float.NEGATIVE_INFINITY
            val fixed = stops.map { s ->
                max = maxOf(max, s.at)
                if (s.at < max) s.copy(at = max) else s
            }
            return if (fixed.size == 1) listOf(fixed[0].copy(at = 0f), fixed[0].copy(at = 1f)) else fixed
        }

        private val SQRT2 = sqrt(2f)
    }
}
