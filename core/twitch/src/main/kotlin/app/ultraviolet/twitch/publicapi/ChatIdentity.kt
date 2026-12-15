package app.ultraviolet.twitch.publicapi

import app.ultraviolet.twitch.live.obj
import app.ultraviolet.twitch.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The viewer's chat identity as twitch.tv's Chat Identity menu has it: the name colour, the global badge (shown in
 * every chat and in whispers) and, in one channel, the badge used there instead of it, with the badges to pick from.
 * Read and changed through the website's GQL with the twitch.tv login ([ViewerGql.chatIdentity]). The query and the
 * mutations are the ones three open-source Twitch clients send (Chatterino forks, Chatone, TwitchUnblock).
 */
data class ChatIdentity(
    val userId: String,
    val login: String,
    val displayName: String,
    /** "#RRGGBB", or null when the viewer never picked one (Twitch then shows a colour of its own). */
    val chatColor: String?,
    /** The badges the viewer may pick as their global one (role and sub badges left out: those aren't picked). */
    val globalBadges: List<IdentityBadge>,
    val selectedGlobal: IdentityBadge?,
    /** The channel asked about, when Twitch knows it. */
    val channelId: String?,
    /** The badges the viewer may use instead of the global one in that channel. */
    val channelBadges: List<IdentityBadge>,
    /** The badge used in that channel instead of the global one; null when the global one shows there. */
    val selectedChannel: IdentityBadge?,
    /** The viewer's subscriber (or founder) badge in that channel; null when not subscribed. */
    val subscriberBadge: IdentityBadge?,
) {
    /** The picked badge that shows next to the name in that channel (its own one, else the global one). */
    val shownBadge: IdentityBadge? get() = selectedChannel ?: selectedGlobal
}

data class IdentityBadge(val setId: String, val version: String, val title: String, val imageUrl: String?) {
    val key: String get() = "$setId/$version"
}

sealed interface IdentityResult {
    data object Done : IdentityResult
    /** Twitch wants its integrity check (only its own apps pass it): change it on Twitch's page instead. */
    data object IntegrityRequired : IdentityResult
    data class Failed(val reason: String) : IdentityResult
}

/** One of the 15 colours every account can pick: Twitch's name for it (GQL, Helix) and the hex it reads back as. */
enum class NamedChatColor(val gqlName: String, val helixName: String, val hex: String) {
    Red("Red", "red", "#FF0000"),
    Blue("Blue", "blue", "#0000FF"),
    Green("Green", "green", "#008000"),
    Firebrick("Firebrick", "firebrick", "#B22222"),
    Coral("Coral", "coral", "#FF7F50"),
    YellowGreen("YellowGreen", "yellow_green", "#9ACD32"),
    OrangeRed("OrangeRed", "orange_red", "#FF4500"),
    SeaGreen("SeaGreen", "sea_green", "#2E8B57"),
    GoldenRod("GoldenRod", "golden_rod", "#DAA520"),
    Chocolate("Chocolate", "chocolate", "#D2691E"),
    CadetBlue("CadetBlue", "cadet_blue", "#5F9EA0"),
    DodgerBlue("DodgerBlue", "dodger_blue", "#1E90FF"),
    HotPink("HotPink", "hot_pink", "#FF69B4"),
    BlueViolet("BlueViolet", "blue_violet", "#8A2BE2"),
    SpringGreen("SpringGreen", "spring_green", "#00FF7F"),
    ;

    companion object {
        fun ofHex(hex: String?): NamedChatColor? = entries.firstOrNull { it.hex.equals(hex, ignoreCase = true) }
    }
}

internal object ChatIdentityGql {
    /** Role, sub and prediction badges come with the lists but are Twitch's to give, not the viewer's to pick. */
    private val NOT_PICKED = setOf(
        "staff", "admin", "global_mod", "lead_moderator", "moderator", "vip", "broadcaster",
        "subscriber", "founder", "predictions",
    )
    private val SUB_BADGES = setOf("subscriber", "founder")

    private const val BADGE = "setID version title imageURL(size: QUADRUPLE)"

    val QUERY = """
        query ChatIdentity(${'$'}channelLogin: String!) {
          currentUser { id login displayName chatColor selectedBadge { $BADGE } availableBadges { $BADGE } }
          user(login: ${'$'}channelLogin) { id self { selectedBadge { $BADGE } availableBadges { $BADGE } } }
        }
    """.trimIndent()

    val COLOR_QUERY = "query ChatColor { currentUser { id chatColor } }"

    val SELECT_GLOBAL = """
        mutation SelectGlobalBadge(${'$'}input: SelectGlobalBadgeInput!) {
          selectGlobalBadge(input: ${'$'}input) { user { id } }
        }
    """.trimIndent()

    val DESELECT_GLOBAL = "mutation DeselectGlobalBadge { deselectGlobalBadge { user { id } } }"

    val SELECT_CHANNEL = """
        mutation SelectChannelBadge(${'$'}input: SelectChannelBadgeInput!) {
          selectChannelBadge(input: ${'$'}input) { isSuccessful user { id } }
        }
    """.trimIndent()

    val DESELECT_CHANNEL = """
        mutation DeselectChannelBadge(${'$'}input: DeselectChannelBadgeInput!) {
          deselectChannelBadge(input: ${'$'}input) { user { id } }
        }
    """.trimIndent()

    val UPDATE_COLOR = """
        mutation UpdateChatColor(${'$'}input: UpdateChatColorInput!) {
          updateChatColor(input: ${'$'}input) { user { id chatColor } }
        }
    """.trimIndent()

    fun parse(data: JsonObject): ChatIdentity? {
        val me = data["currentUser"] as? JsonObject ?: return null
        val userId = me.str("id")?.takeIf { it.isNotEmpty() } ?: return null
        val channel = data["user"] as? JsonObject
        val self = channel?.obj("self")
        val channelAll = badges(self?.get("availableBadges"))
        val selectedChannel = self?.obj("selectedBadge")?.let(::badge)
        return ChatIdentity(
            userId = userId,
            login = me.str("login").orEmpty(),
            displayName = me.str("displayName").orEmpty(),
            chatColor = me.str("chatColor")?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("#")) it.uppercase() else "#${it.uppercase()}" },
            globalBadges = badges(me["availableBadges"]).filter { it.setId !in NOT_PICKED },
            selectedGlobal = me.obj("selectedBadge")?.let(::badge),
            channelId = channel?.str("id"),
            channelBadges = channelAll.filter { it.setId !in NOT_PICKED },
            // A sub badge there as "selected" is the sub badge itself, not a badge picked for the channel.
            selectedChannel = selectedChannel?.takeIf { it.setId !in SUB_BADGES },
            subscriberBadge = channelAll.firstOrNull { it.setId == "founder" } ?: channelAll.firstOrNull { it.setId == "subscriber" }
                ?: selectedChannel?.takeIf { it.setId in SUB_BADGES },
        )
    }

    /** `currentUser.chatColor` in a [COLOR_QUERY] or [UPDATE_COLOR] answer, as "#RRGGBB". */
    fun color(data: JsonObject): String? =
        ((data["currentUser"] as? JsonObject) ?: (data["updateChatColor"] as? JsonObject)?.obj("user"))
            ?.str("chatColor")?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("#")) it.uppercase() else "#${it.uppercase()}" }

    private fun badges(element: Any?): List<IdentityBadge> =
        (element as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::badge) }.distinctBy { it.key }

    private fun badge(o: JsonObject): IdentityBadge? {
        val setId = o.str("setID")?.takeIf { it.isNotEmpty() } ?: return null
        return IdentityBadge(setId, o.str("version").orEmpty(), o.str("title")?.takeIf { it.isNotBlank() } ?: setId, o.str("imageURL"))
    }
}
