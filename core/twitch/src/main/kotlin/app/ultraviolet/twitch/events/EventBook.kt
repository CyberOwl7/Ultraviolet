package app.ultraviolet.twitch.events

import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.arr
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.live.LiveEventParser
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.ceil

/**
 * What the app knows about Twitch's current events beyond the live data: names, colours, pictures, and whole new bars. It is
 * `events/events.json` in the repository, which the app fetches by itself, so an event Twitch starts tomorrow can show
 * without a new version. How to write it: `events/README.md`.
 *
 * It comes over the network, so it can only ever show things: texts, https pictures, https links the viewer has to tap, and
 * signed out questions to Twitch that read ([EventBar.Source]). A part that can't be read is left out, the rest is kept.
 */
data class EventBook(
    /** Built-in bars that are switched off for everyone ([Off]). */
    val off: Set<String> = emptySet(),
    /** Looks for the gift sub event. */
    val giftEvents: List<EventLook> = emptyList(),
    val bars: List<EventBar> = emptyList(),
) {
    /** The look of the gift sub event running at [nowMs], or null when the book has none for it. */
    fun giftEvent(nowMs: Long): EventLook? = giftEvents.firstOrNull { it.window.holds(nowMs) }

    /** The bars for a channel at [nowMs], the first one of each ID. */
    fun barsFor(channelId: String, categoryId: String?, nowMs: Long): List<EventBar> =
        bars.filter { it.window.holds(nowMs) && it.where.holds(channelId, categoryId) }.distinctBy { it.id }

    companion object {
        /** Bars of its own newer than this version: the app is too old for them. */
        const val VERSION = 1
        /** More than enough for a file of texts. */
        const val MAX_BYTES = 512L * 1024
        private const val MAX_BARS = 20

        /** [text] read; throws when it isn't a book at all. */
        fun parse(text: String): EventBook {
            val root = TwitchJson.parseToJsonElement(text) as? JsonObject ?: throw IllegalArgumentException("Not an event book")
            return EventBook(
                off = root.arr("off").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
                giftEvents = root.objects("giftEvents").mapNotNull { runCatching { look(it) }.getOrNull() },
                bars = root.objects("bars").filter { (it.int("version") ?: 1) <= VERSION }.take(MAX_BARS).mapNotNull { runCatching { bar(it) }.getOrNull() },
            )
        }

        private fun window(o: JsonObject): EventWindow {
            // A date that can't be read must not mean "always".
            fun time(key: String, broken: Long): Long? = o[key]?.let { LiveEventParser.millis(it) ?: broken }
            return EventWindow(time("from", Long.MAX_VALUE), time("until", 0))
        }

        private fun style(o: JsonObject): EventStyle = EventStyle(
            background = color(o.str("background")), deep = color(o.str("deep")), accent = color(o.str("accent")), text = color(o.str("text")),
            imageUrl = o.str("image")?.let(::https),
        )

        private fun look(o: JsonObject): EventLook? = EventLook(
            id = o.str("id") ?: return null,
            window = window(o),
            name = LocalText.of(o["name"]),
            about = LocalText.of(o["about"]),
            link = o.str("link")?.let(::https),
            style = o.obj("style")?.let(::style) ?: EventStyle(),
            partner = o.obj("partner")?.let { p -> EventLook.Partner(window(p), LocalText.of(p["name"]), p.obj("style")?.let(::style) ?: EventStyle()) },
            last = o.obj("last")?.let { l -> EventLook.Last(window(l), LocalText.of(l["about"]), l.obj("style")?.let(::style) ?: EventStyle()) },
        )

        private fun bar(o: JsonObject): EventBar? {
            val source = o.obj("source")
            return EventBar(
                id = o.str("id")?.ifBlank { null } ?: return null,
                window = window(o),
                where = o.obj("where")?.let { w -> EventBar.Where(w.strings("channels"), w.strings("categories")) } ?: EventBar.Where(),
                title = LocalText.of(o["title"]).takeIf { !it.isEmpty } ?: return null,
                text = LocalText.of(o["text"]),
                details = LocalText.of(o["details"]),
                button = LocalText.of(o["button"]),
                link = o.str("link")?.let(::https),
                style = o.obj("style")?.let(::style) ?: EventStyle(),
                // Named but not usable: no bar rather than one that shows blanks.
                source = if (source == null) null else source(source) ?: return null,
            )
        }

        private fun source(o: JsonObject): EventBar.Source? {
            val query = o.str("query")?.takeIf { EventBar.Source.reads(it) } ?: return null
            val values = o.obj("values")?.entries.orEmpty().mapNotNull { (name, v) -> value(v)?.let { name to it } }
            return EventBar.Source(
                query = query,
                values = values,
                shownWhen = o.str("shownWhen"),
                everySeconds = (o.int("everySeconds") ?: 120).coerceIn(30, 3600),
                topic = o.str("topic")?.takeIf { it.length < 200 && "{channel}" in it },
                current = o.str("current"),
                target = o.str("target"),
                endsAt = o.str("endsAt"),
            )
        }

        private fun value(v: JsonElement): EventBar.Value? = when (v) {
            is JsonPrimitive -> v.contentOrNull?.let { EventBar.Value(path = it) }
            is JsonObject -> EventBar.Value(
                path = v.str("path"), of = v.str("of"), minus = v.str("minus"), over = v.str("over"),
                add = (v["add"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            ).takeIf { it.path != null || it.of != null }
            else -> null
        }

        private fun JsonObject.strings(key: String): Set<String> = arr(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    /** Names for [off]. */
    object Off {
        const val GIFTS = "gifts"
        const val LEADERBOARDS = "leaderboards"
        const val GOALS = "goals"
        const val SPONSORS = "sponsors"
        const val CHARITY = "charity"
        const val EXTENSIONS = "extensions"
    }
}

/** From when until when something shows (epoch ms; null: no limit). */
data class EventWindow(val from: Long? = null, val until: Long? = null) {
    fun holds(nowMs: Long): Boolean = (from == null || nowMs >= from) && (until == null || nowMs < until)
}

/** Colours as `#RRGGBB`; what is missing is the app's own. [background] runs into [deep]. */
data class EventStyle(
    val background: String? = null, val deep: String? = null, val accent: String? = null, val text: String? = null, val imageUrl: String? = null,
)

/** A text in several languages: `"Hello"` or `{"en": "Hello", "de": "Hallo"}`. */
data class LocalText(private val texts: Map<String, String>) {
    val isEmpty: Boolean get() = texts.isEmpty()

    /** In the first of [languages] (tags such as `pt-BR`, best first) there is, else in English, else in any. */
    fun get(languages: List<String>): String {
        for (tag in languages) {
            val lower = tag.lowercase()
            texts[lower]?.let { return it }
            // zh-Hant-TW: zh-hant, then zh.
            val parts = lower.split('-')
            for (n in parts.size - 1 downTo 1) texts[parts.take(n).joinToString("-")]?.let { return it }
        }
        return texts["en"] ?: texts.values.firstOrNull().orEmpty()
    }

    companion object {
        private const val MAX = 600
        val EMPTY = LocalText(emptyMap())

        fun of(v: JsonElement?): LocalText = when (v) {
            is JsonPrimitive -> v.contentOrNull?.ifBlank { null }?.let { LocalText(mapOf("en" to it.take(MAX))) } ?: EMPTY
            is JsonObject -> LocalText(v.entries.mapNotNull { (k, t) -> (t as? JsonPrimitive)?.contentOrNull?.ifBlank { null }?.let { k.lowercase() to it.take(MAX) } }.toMap())
            else -> EMPTY
        }
    }
}

/** How the gift sub event looks and what it is called. */
data class EventLook(
    val id: String,
    val window: EventWindow,
    val name: LocalText = LocalText.EMPTY,
    val about: LocalText = LocalText.EMPTY,
    val link: String? = null,
    val style: EventStyle = EventStyle(),
    /** The event's partner, shown where Twitch asks for it. */
    val partner: Partner? = null,
    /** Its last hours. */
    val last: Last? = null,
) {
    data class Partner(val window: EventWindow, val name: LocalText, val style: EventStyle)
    data class Last(val window: EventWindow, val about: LocalText, val style: EventStyle)

    fun styleAt(nowMs: Long, partnerShown: Boolean): EventStyle = when {
        last?.window?.holds(nowMs) == true -> style.with(last.style)
        partnerShown && partner?.window?.holds(nowMs) == true -> style.with(partner.style)
        else -> style
    }

    fun aboutAt(nowMs: Long): LocalText = last?.takeIf { it.window.holds(nowMs) }?.about?.takeIf { !it.isEmpty } ?: about

    fun partnerAt(nowMs: Long, partnerShown: Boolean): LocalText? = partner?.takeIf { partnerShown && it.window.holds(nowMs) && !it.name.isEmpty }?.name

    private fun EventStyle.with(o: EventStyle) = EventStyle(o.background ?: background, o.deep ?: deep, o.accent ?: accent, o.text ?: text, o.imageUrl ?: imageUrl)
}

/** A bar written in the book: a notice, or one with live numbers from Twitch ([source]). */
data class EventBar(
    val id: String,
    val window: EventWindow,
    val where: Where = Where(),
    /** Texts can have `{name}` in them, a value of [source]. */
    val title: LocalText,
    val text: LocalText = LocalText.EMPTY,
    val details: LocalText = LocalText.EMPTY,
    val button: LocalText = LocalText.EMPTY,
    val link: String? = null,
    val style: EventStyle = EventStyle(),
    val source: Source? = null,
) {
    /** In which channels (IDs) or categories (IDs); both empty: everywhere. */
    data class Where(val channels: Set<String> = emptySet(), val categories: Set<String> = emptySet()) {
        fun holds(channelId: String, categoryId: String?): Boolean =
            (channels.isEmpty() && categories.isEmpty()) || channelId in channels || (categoryId != null && categoryId in categories)
    }

    /**
     * A question to Twitch's website API, asked signed out, with the channel's ID as `$id`. [values] name what is taken from
     * the answer; [shownWhen] names the one without which there is no bar (missing, false, 0 or empty).
     */
    data class Source(
        val query: String,
        val values: List<Pair<String, Value>>,
        val shownWhen: String? = null,
        val everySeconds: Int = 120,
        /** A live topic (with `{channel}`): each message asks again. */
        val topic: String? = null,
        /** The names of the values that make its progress bar, and of the time it ends. */
        val current: String? = null,
        val target: String? = null,
        val endsAt: String? = null,
    ) {
        /** The values of an answer's `data`, or null when the bar isn't to be shown. */
        fun read(data: JsonObject): Map<String, String>? {
            val found = LinkedHashMap<String, String>()
            for ((name, value) in values) value.read(data, found)?.let { found[name] = it }
            if (shownWhen != null && found[shownWhen].let { it.isNullOrBlank() || it == "false" || it == "0" }) return null
            return found
        }

        companion object {
            private val CHANGES = Regex("""\b(mutation|subscription)\b""")

            /** Whether [query] is one question that only reads. */
            fun reads(query: String): Boolean = query.length <= 4_000 && query.trimStart().startsWith("query") && !CHANGES.containsMatchIn(query)
        }
    }

    /**
     * One value: at [path] (`channel.hypeTrain.level.value`, a number for a place in a list), or worked out from earlier ones:
     * `(of - minus) / over + add`, rounded up when divided.
     */
    data class Value(val path: String? = null, val of: String? = null, val minus: String? = null, val over: String? = null, val add: Double = 0.0) {
        internal fun read(data: JsonObject, known: Map<String, String>): String? {
            if (path != null) return at(data, path)?.let { if (add == 0.0) it else it.toDoubleOrNull()?.let { n -> plain(n + add) } }
            var n = known[of]?.toDoubleOrNull() ?: return null
            if (minus != null) n -= known[minus]?.toDoubleOrNull() ?: return null
            if (over != null) n = ceil(n / (known[over]?.toDoubleOrNull()?.takeIf { it != 0.0 } ?: return null))
            return plain(n + add)
        }

        private fun plain(n: Double): String = if (n == Math.rint(n)) n.toLong().toString() else n.toString()

        private fun at(data: JsonObject, path: String): String? {
            var e: JsonElement = data
            for (key in path.split('.')) {
                e = when (val here = e) {
                    is JsonObject -> here[key]
                    is JsonArray -> key.toIntOrNull()?.let { here.getOrNull(it) }
                    else -> null
                } ?: return null
            }
            return (e as? JsonPrimitive)?.contentOrNull ?: if (e is JsonObject || e is JsonArray) "true" else null
        }
    }

    companion object {
        private val NAME = Regex("""\{(\w+)\}""")

        /** [text] with its `{name}`s filled in, or null when one is missing. */
        fun fill(text: String, values: Map<String, String>): String? {
            var missing = false
            val filled = NAME.replace(text) { m -> values[m.groupValues[1]]?.replace("\n", " ") ?: "".also { missing = true } }
            return filled.takeIf { !missing }
        }
    }
}
