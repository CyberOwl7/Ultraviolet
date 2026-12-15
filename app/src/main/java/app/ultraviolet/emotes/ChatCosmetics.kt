package app.ultraviolet.emotes

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ultraviolet.chat.BadgeKinds
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.SevenTvCosmeticStore
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.emotes.StvBadge
import app.ultraviolet.twitch.emotes.StvPaint
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** A chatter's 7TV look: the paint over their name and the badge after their Twitch badges (either may be null). */
data class UserCosmetics(val paint: StvPaint?, val badge: StvBadge?)

/**
 * 7TV paints and badges of the people in open chats, from the EventAPI connection LiveEmotes already holds
 * (`cosmetic.create` + `entitlement.create/delete` in each room's channel context, so multi-view rooms too).
 *
 * Memory stays bounded: the store keeps the last 3,000 users and 1,500 cosmetics, the per-user Compose states only
 * exist for users whose messages were drawn (LRU of [MAX_STATES]), paint images an LRU of [MAX_IMAGES], and all of it
 * is dropped when no chat is open. Reading [of] in composition re-draws a line when that user's look arrives.
 *
 * Follows the 7TV switch (Settings › Emotes) and Settings › Chat: "7TV name paints" and the "7TV" badge group.
 */
@Singleton
class ChatCosmetics @Inject constructor(
    @ApplicationContext private val context: Context,
    settings: SettingsStore,
    display: ChatDisplaySettings,
    @AppScope private val scope: CoroutineScope,
) {
    private val store = SevenTvCosmeticStore()
    private val lock = Any()
    private val states = lruMap<String, MutableState<UserCosmetics?>>(MAX_STATES)
    private val images = lruMap<String, MutableState<Bitmap?>>(MAX_IMAGES)

    /** 7TV is on (Settings › Emotes): badges may be drawn. */
    var enabled by mutableStateOf(true)
        private set

    /** 7TV is on and "7TV name paints" too. */
    var paints by mutableStateOf(true)
        private set

    /** 7TV is on and its badges aren't hidden (Settings › Chat badge groups; for places without a ChatDecor). */
    var badges by mutableStateOf(true)
        private set

    init {
        scope.launch {
            combine(settings.emoteProviders, display.prefs) { providers, prefs -> (EmoteProvider.SevenTv in providers) to prefs }
                .collect { (on, prefs) ->
                    enabled = on
                    paints = on && prefs.stvPaints
                    badges = on && BadgeKinds.visible(BadgeKinds.SEVEN_TV_SET, prefs)
                }
        }
    }

    /** From LiveEmotes: a cosmetic or a PAINT / BADGE entitlement. */
    fun handle(event: SevenTvEvent) {
        val changed = store.apply(event)
        if (changed.isEmpty()) return
        synchronized(lock) {
            changed.forEach { id -> states[id]?.let { it.value = resolve(id) } }
        }
    }

    /** [twitchUserId]'s look, or null; read in composition so the line follows changes. Only users drawn are tracked. */
    fun of(twitchUserId: String): UserCosmetics? {
        if (twitchUserId.isEmpty() || !enabled) return null
        val state = synchronized(lock) { states.getOrPut(twitchUserId) { mutableStateOf(resolve(twitchUserId)) } }
        return state.value
    }

    /** A badge by its ID (for the badge sheet). */
    fun badge(id: String): StvBadge? = store.badge(id)

    /**
     * The first frame of an image paint's picture, loading it if needed (the state turns non-null when it's there;
     * animated paints stay still). Without hardware bitmaps, since it's drawn through a BitmapShader.
     */
    fun paintImage(url: String): State<Bitmap?> {
        val (state, load) = synchronized(lock) {
            images[url]?.let { return it }
            val s = mutableStateOf<Bitmap?>(null)
            images[url] = s
            s to true
        }
        if (load) scope.launch {
            val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
            val result = runCatching { SingletonImageLoader.get(context).execute(request) }.getOrNull()
            val bitmap = (result as? SuccessResult)?.image?.let { runCatching { it.toBitmap() }.getOrNull() }
            if (bitmap == null) {
                DebugLog.warn(TAG, "A 7TV paint image didn't load; the name keeps its colour")
                synchronized(lock) { images.remove(url) } // tried again next time it's drawn
            } else {
                state.value = bitmap
            }
        }
        return state
    }

    /** No chat open any more: forget everyone. */
    fun clear() {
        store.clear()
        synchronized(lock) {
            states.clear()
            images.clear()
        }
    }

    private fun resolve(id: String): UserCosmetics? {
        val paint = store.paintOf(id)
        val badge = store.badgeOf(id)
        return if (paint == null && badge == null) null else UserCosmetics(paint, badge)
    }

    private companion object {
        const val TAG = "7tv"
        const val MAX_STATES = 2_000
        const val MAX_IMAGES = 64

        fun <K, V> lruMap(max: Int) = object : LinkedHashMap<K, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }
    }
}
