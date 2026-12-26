package app.ultraviolet.chat

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ultraviolet.settings.enumOr
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.chat.NoticeCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.chatDisplay by guardedDataStore("chat_display")

/** When each chat line shows the time it was sent. */
enum class TimestampStyle { None, Minutes, Seconds, WithDate }

/** How a deleted message or one of a timed-out user looks (tap shows / hides it again). */
enum class DeletedStyle { Greyed, StrikeThrough, Blurred, Hidden }

/** How a message from another channel of a Shared Chat session is marked. */
enum class SharedMarker { Avatar, Name, None }

/** How a /me (action) message's text looks: Twitch shows it in italics; older Twitch used the chatter's color. */
enum class MeStyle { Italic, Colored, Both }

/** Kinds of chat badges that can be hidden as a group (see [BadgeKinds]). */
enum class BadgeCategory { Roles, Subscriber, Bits, Predictions, Twitch, Other, SevenTv }

data class ChatDisplayPrefs(
    val timestamps: TimestampStyle = TimestampStyle.None,
    val deleted: DeletedStyle = DeletedStyle.Greyed,
    val sharedMarker: SharedMarker = SharedMarker.Avatar,
    val meStyle: MeStyle = MeStyle.Italic,
    /** Badge groups not shown. */
    val hiddenBadgeCategories: Set<BadgeCategory> = emptySet(),
    /** Single badge sets not shown (set IDs, e.g. "glhf-pledge"). */
    val hiddenBadgeSets: Set<String> = emptySet(),
    /** Badge size relative to the text (1 = as before). */
    val badgeScale: Float = 1f,
    /** Chat text size relative to the app's (1 = as before); the badges and emotes follow it. */
    val textScale: Float = 1f,
    /** Repeated channel point redemptions of one viewer in one row with ×N. */
    val stackRedemptions: Boolean = true,
    /** Subs, gifts, raids, announcements and the like as cards in chat (off: one plain line each). */
    val eventCards: Boolean = true,
    /** Polls, predictions, hype trains and raids out in chat too, not only as banners over it. */
    val liveEventCards: Boolean = true,
    /** Follows, ad breaks, stream, reward and goal changes in chat. */
    val channelEvents: Boolean = true,
    /** Timeouts and bans and, where the user moderates, the mod log, held messages and the like in chat. */
    val modEvents: Boolean = true,
    /** The user's own channel points as they are earned, in chat. */
    val pointsEvents: Boolean = true,
    /** Subs, gifts, raids and the like (announcements stay, and what someone wrote with theirs). */
    val chatNotices: Boolean = true,
    /** Channel point rewards and power-ups redeemed without a message. */
    val redemptionLines: Boolean = true,
    /** "Joining chat", "Connected to chat" and how the stream plays, each time a channel opens. Off: only what changed since. */
    val joinNotes: Boolean = false,
    /** The connection going and coming back while in a chat. */
    val connectionNotes: Boolean = true,
    /** The chat's modes, Shared Chat, chat cleared. */
    val roomNotes: Boolean = true,
    /** The keyboard stays open after sending a message, ready for the next (off: it closes). */
    val keepKeyboardAfterSend: Boolean = true,
    /** Claim the channel points bonus chest automatically while watching (needs the twitch.tv login). Off by default. */
    val autoClaim: Boolean = false,
    /**
     * Accessibility: when Twitch refuses the app's claim (integrity check), press the bonus button on Twitch's own
     * signed-in chat page, in the background, instead of asking the user to do it. Off by default.
     */
    val claimOnPage: Boolean = false,
    /** The rewards list's "no confirmation" switch skips the dialog up to this many points. */
    val quickRedeemMax: Int = ChatDisplaySettings.DEFAULT_QUICK_REDEEM_MAX,
    /** That switch, kept until the user turns it off. */
    val quickRedeem: Boolean = false,
    /** 7TV name paints on usernames (only while 7TV is on in Settings › Emotes). */
    val stvPaints: Boolean = true,
    /** Minutes chat stays connected with the app in the background (BackgroundChat), or BackgroundChatPolicy.ALWAYS. */
    val backgroundMinutes: Int = BackgroundChatPolicy.DEFAULT_MINUTES,
    /**
     * Rewards and Bits & subs as floating buttons over the chat (on by default); off: only the points bar's own
     * buttons (balance, diamond), which are there either way.
     */
    val floatingChatButtons: Boolean = true,
    /** Chat waits while the video is further behind live than usual, so it doesn't tell what comes next (ChatDelays). */
    val keepInStep: Boolean = true,
) {
    /** What the switches above leave out of the chat. */
    val hiddenEventGroups: Set<NoticeCategory.Group>
        get() = setOfNotNull(
            NoticeCategory.Group.LIVE.takeIf { !liveEventCards },
            NoticeCategory.Group.CHANNEL.takeIf { !channelEvents },
            NoticeCategory.Group.MODERATION.takeIf { !modEvents },
            NoticeCategory.Group.POINTS.takeIf { !pointsEvents },
            NoticeCategory.Group.CHAT.takeIf { !chatNotices },
        )

    /** Focus (the player's menu): messages and announcements, problems and answers to what the user does. */
    fun focused() = copy(
        liveEventCards = false, channelEvents = false, modEvents = false, pointsEvents = false, chatNotices = false,
        redemptionLines = false, joinNotes = false, connectionNotes = false, roomNotes = false,
    )
}

@Singleton
class ChatDisplaySettings @Inject constructor(@ApplicationContext private val context: Context) {
    private val timestampsKey = stringPreferencesKey("timestamps")
    private val deletedKey = stringPreferencesKey("deleted")
    private val sharedKey = stringPreferencesKey("shared_marker")
    private val hiddenCategoriesKey = stringSetPreferencesKey("hidden_badge_categories")
    private val hiddenSetsKey = stringSetPreferencesKey("hidden_badge_sets")
    private val badgeScaleKey = floatPreferencesKey("badge_scale")
    private val textScaleKey = floatPreferencesKey("text_scale")
    private val stackKey = booleanPreferencesKey("stack_redemptions")
    private val cardsKey = booleanPreferencesKey("event_cards")
    private val liveCardsKey = booleanPreferencesKey("live_event_cards")
    private val channelEventsKey = booleanPreferencesKey("channel_events")
    private val modEventsKey = booleanPreferencesKey("mod_events")
    private val pointsEventsKey = booleanPreferencesKey("points_events")
    private val chatNoticesKey = booleanPreferencesKey("chat_notices")
    private val redemptionLinesKey = booleanPreferencesKey("redemption_lines")
    private val joinNotesKey = booleanPreferencesKey("join_notes")
    private val connectionNotesKey = booleanPreferencesKey("connection_notes")
    private val roomNotesKey = booleanPreferencesKey("room_notes")
    private val keepKeyboardKey = booleanPreferencesKey("keep_keyboard_after_send")
    private val meStyleKey = stringPreferencesKey("me_style")
    private val autoClaimKey = booleanPreferencesKey("auto_claim")
    private val claimOnPageKey = booleanPreferencesKey("claim_on_page")
    private val quickRedeemKey = intPreferencesKey("quick_redeem_max")
    private val quickRedeemOnKey = booleanPreferencesKey("quick_redeem_on")
    private val stvPaintsKey = booleanPreferencesKey("stv_paints")
    private val backgroundKey = intPreferencesKey("background_minutes")
    private val floatingButtonsKey = booleanPreferencesKey("floating_chat_buttons")
    private val keepInStepKey = booleanPreferencesKey("keep_in_step")

    val prefs: Flow<ChatDisplayPrefs> = context.chatDisplay.data.map { p ->
        val d = ChatDisplayPrefs()
        ChatDisplayPrefs(
            timestamps = enumOr(p[timestampsKey], d.timestamps),
            deleted = enumOr(p[deletedKey], d.deleted),
            sharedMarker = enumOr(p[sharedKey], d.sharedMarker),
            meStyle = enumOr(p[meStyleKey], d.meStyle),
            hiddenBadgeCategories = p[hiddenCategoriesKey].orEmpty().mapNotNull { n -> BadgeCategory.entries.firstOrNull { it.name == n } }.toSet(),
            hiddenBadgeSets = p[hiddenSetsKey].orEmpty(),
            badgeScale = (p[badgeScaleKey] ?: d.badgeScale).coerceIn(MIN_BADGE_SCALE, MAX_BADGE_SCALE),
            textScale = (p[textScaleKey] ?: d.textScale).coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE),
            stackRedemptions = p[stackKey] ?: d.stackRedemptions,
            eventCards = p[cardsKey] ?: d.eventCards,
            liveEventCards = p[liveCardsKey] ?: d.liveEventCards,
            channelEvents = p[channelEventsKey] ?: d.channelEvents,
            modEvents = p[modEventsKey] ?: d.modEvents,
            pointsEvents = p[pointsEventsKey] ?: d.pointsEvents,
            chatNotices = p[chatNoticesKey] ?: d.chatNotices,
            redemptionLines = p[redemptionLinesKey] ?: d.redemptionLines,
            joinNotes = p[joinNotesKey] ?: d.joinNotes,
            connectionNotes = p[connectionNotesKey] ?: d.connectionNotes,
            roomNotes = p[roomNotesKey] ?: d.roomNotes,
            keepKeyboardAfterSend = p[keepKeyboardKey] ?: d.keepKeyboardAfterSend,
            autoClaim = p[autoClaimKey] ?: d.autoClaim,
            claimOnPage = p[claimOnPageKey] ?: d.claimOnPage,
            quickRedeemMax = (p[quickRedeemKey] ?: d.quickRedeemMax).coerceAtLeast(0),
            quickRedeem = p[quickRedeemOnKey] ?: d.quickRedeem,
            stvPaints = p[stvPaintsKey] ?: d.stvPaints,
            backgroundMinutes = backgroundMinutes(p[backgroundKey]),
            floatingChatButtons = p[floatingButtonsKey] ?: d.floatingChatButtons,
            keepInStep = p[keepInStepKey] ?: d.keepInStep,
        )
    }.distinctUntilChanged()

    suspend fun setTimestamps(style: TimestampStyle) = context.chatDisplay.edit { it[timestampsKey] = style.name }
    suspend fun setDeleted(style: DeletedStyle) = context.chatDisplay.edit { it[deletedKey] = style.name }
    suspend fun setSharedMarker(marker: SharedMarker) = context.chatDisplay.edit { it[sharedKey] = marker.name }
    suspend fun setTextScale(scale: Float) = context.chatDisplay.edit { it[textScaleKey] = scale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) }
    suspend fun setBadgeScale(scale: Float) = context.chatDisplay.edit { it[badgeScaleKey] = scale.coerceIn(MIN_BADGE_SCALE, MAX_BADGE_SCALE) }
    suspend fun setStackRedemptions(on: Boolean) = context.chatDisplay.edit { it[stackKey] = on }
    suspend fun setEventCards(on: Boolean) = context.chatDisplay.edit { it[cardsKey] = on }
    suspend fun setLiveEventCards(on: Boolean) = context.chatDisplay.edit { it[liveCardsKey] = on }
    suspend fun setChannelEvents(on: Boolean) = context.chatDisplay.edit { it[channelEventsKey] = on }
    suspend fun setModEvents(on: Boolean) = context.chatDisplay.edit { it[modEventsKey] = on }
    suspend fun setPointsEvents(on: Boolean) = context.chatDisplay.edit { it[pointsEventsKey] = on }
    suspend fun setChatNotices(on: Boolean) = context.chatDisplay.edit { it[chatNoticesKey] = on }
    suspend fun setRedemptionLines(on: Boolean) = context.chatDisplay.edit { it[redemptionLinesKey] = on }
    suspend fun setJoinNotes(on: Boolean) = context.chatDisplay.edit { it[joinNotesKey] = on }
    suspend fun setConnectionNotes(on: Boolean) = context.chatDisplay.edit { it[connectionNotesKey] = on }
    suspend fun setRoomNotes(on: Boolean) = context.chatDisplay.edit { it[roomNotesKey] = on }
    suspend fun setKeepKeyboardAfterSend(on: Boolean) = context.chatDisplay.edit { it[keepKeyboardKey] = on }
    suspend fun setMeStyle(style: MeStyle) = context.chatDisplay.edit { it[meStyleKey] = style.name }
    suspend fun setAutoClaim(on: Boolean) = context.chatDisplay.edit { it[autoClaimKey] = on }
    suspend fun setClaimOnPage(on: Boolean) = context.chatDisplay.edit { it[claimOnPageKey] = on }
    suspend fun setQuickRedeemMax(points: Int) = context.chatDisplay.edit { it[quickRedeemKey] = points.coerceAtLeast(0) }
    suspend fun setQuickRedeem(on: Boolean) = context.chatDisplay.edit { it[quickRedeemOnKey] = on }
    suspend fun setStvPaints(on: Boolean) = context.chatDisplay.edit { it[stvPaintsKey] = on }
    suspend fun setBackgroundMinutes(minutes: Int) = context.chatDisplay.edit { it[backgroundKey] = backgroundMinutes(minutes) }
    suspend fun setFloatingChatButtons(on: Boolean) = context.chatDisplay.edit { it[floatingButtonsKey] = on }
    suspend fun setKeepInStep(on: Boolean) = context.chatDisplay.edit { it[keepInStepKey] = on }

    suspend fun setBadgeCategoryHidden(category: BadgeCategory, hidden: Boolean) = context.chatDisplay.edit { p ->
        val now = p[hiddenCategoriesKey].orEmpty()
        p[hiddenCategoriesKey] = if (hidden) now + category.name else now - category.name
    }

    suspend fun setBadgeSetHidden(setId: String, hidden: Boolean) = context.chatDisplay.edit { p ->
        val now = p[hiddenSetsKey].orEmpty()
        p[hiddenSetsKey] = if (hidden) now + setId else now - setId
    }

    companion object {
        const val MIN_BADGE_SCALE = 0.7f
        const val MAX_BADGE_SCALE = 1.6f
        const val MIN_TEXT_SCALE = 0.7f
        const val MAX_TEXT_SCALE = 2f
        const val DEFAULT_QUICK_REDEEM_MAX = 500

        /** A stored choice, kept to what Settings offers: ALWAYS, or at least the default 5 minutes. */
        fun backgroundMinutes(stored: Int?): Int = when {
            stored == null -> BackgroundChatPolicy.DEFAULT_MINUTES
            stored == BackgroundChatPolicy.ALWAYS -> stored
            else -> stored.coerceIn(BackgroundChatPolicy.DEFAULT_MINUTES, 24 * 60)
        }
    }
}

/** Which [BadgeCategory] a Twitch badge set belongs to. */
object BadgeKinds {
    private val roles = setOf("broadcaster", "moderator", "lead_moderator", "vip", "founder", "artist-badge", "partner")
    private val twitch = setOf("staff", "admin", "global_mod", "turbo", "premium", "no_audio", "no_video")

    /** The badge "set" a 7TV badge counts as (one set for all of them; see ChatCosmetics). */
    const val SEVEN_TV_SET = "7tv"

    fun categoryOf(setId: String): BadgeCategory = when {
        setId == SEVEN_TV_SET -> BadgeCategory.SevenTv
        setId in roles -> BadgeCategory.Roles
        setId == "subscriber" || setId == "sub-gifter" || setId == "sub-gift-leader" -> BadgeCategory.Subscriber
        setId == "bits" || setId == "bits-leader" || setId == "bits-charity" -> BadgeCategory.Bits
        setId == "predictions" -> BadgeCategory.Predictions
        setId in twitch -> BadgeCategory.Twitch
        else -> BadgeCategory.Other
    }

    fun visible(setId: String, prefs: ChatDisplayPrefs): Boolean =
        setId !in prefs.hiddenBadgeSets && categoryOf(setId) !in prefs.hiddenBadgeCategories
}
