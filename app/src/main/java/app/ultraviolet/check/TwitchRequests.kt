package app.ultraviolet.check

import androidx.annotation.StringRes
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.chat.ChatHistorySettings
import app.ultraviolet.events.EventBooks
import app.ultraviolet.language.AppTexts
import app.ultraviolet.playback.IntegrityGrabber
import app.ultraviolet.session.IntegrityTokenStore
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.TvLoginStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.auth.TokenOwner
import app.ultraviolet.twitch.await
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.AnonymousChat
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.chat.RecentMessages
import app.ultraviolet.twitch.check.IntegrityProbe
import app.ultraviolet.twitch.check.Trouble
import app.ultraviolet.twitch.check.TroubleListener
import app.ultraviolet.twitch.check.readOnly
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.getUserEmotes
import app.ultraviolet.twitch.events.ChannelNowGql
import app.ultraviolet.twitch.events.EventBook
import app.ultraviolet.twitch.events.HypeTrainGql
import app.ultraviolet.twitch.eventsub.ConnectionStatus
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.extensions.ExtensionsGql
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.gql.GqlTagStreams
import app.ultraviolet.twitch.gql.GqlWhispers
import app.ultraviolet.twitch.gql.ShoutResult
import app.ultraviolet.twitch.gql.TvGqlRouting
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.gql.WhisperHistoryResult
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.Video
import app.ultraviolet.twitch.helix.getAdSchedule
import app.ultraviolet.twitch.helix.getAllBlockedTerms
import app.ultraviolet.twitch.helix.getAllModeratedChannels
import app.ultraviolet.twitch.helix.getAllModerators
import app.ultraviolet.twitch.helix.getAllVips
import app.ultraviolet.twitch.helix.getBannedUsers
import app.ultraviolet.twitch.helix.getBlockedUsers
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.twitch.helix.getChannelInformation
import app.ultraviolet.twitch.helix.getChatSettings
import app.ultraviolet.twitch.helix.getCustomRewards
import app.ultraviolet.twitch.helix.getFollowedChannels
import app.ultraviolet.twitch.helix.getPinnedChatMessage
import app.ultraviolet.twitch.helix.getPolls
import app.ultraviolet.twitch.helix.getPredictions
import app.ultraviolet.twitch.helix.getSchedule
import app.ultraviolet.twitch.helix.getShieldMode
import app.ultraviolet.twitch.helix.getTopGames
import app.ultraviolet.twitch.helix.getUnbanRequests
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.twitch.helix.searchCategories
import app.ultraviolet.twitch.live.DropEvents
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.live.HermesStatus
import app.ultraviolet.twitch.live.LiveExtraTopics
import app.ultraviolet.twitch.live.LiveStateGql
import app.ultraviolet.twitch.live.LiveTopics
import app.ultraviolet.twitch.moderation.ModTypes
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.VideoPlaybackException
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import app.ultraviolet.twitch.publicapi.TwitchPublic
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.spade.MinuteWatched
import app.ultraviolet.twitch.stream.ChannelChanges
import app.ultraviolet.twitch.stream.StreamEvents
import app.ultraviolet.twitch.text
import app.ultraviolet.ui.stream.uiText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import okhttp3.Request

/**
 * What the Twitch check asks, with the app's own code and the user's logins. Nothing of it can change the account:
 *
 * - Requests go through [readOnly], which lets no change leave the phone. The parts of the app used as they are (the event
 *   sockets, playback, emotes) only read.
 * - Changes ([CheckItem.change]) are rehearsed in a form Twitch can't carry out (DryRun).
 * - Watch time is only asked whether it would get through ([MinuteWatched.reachable]); no minute is reported.
 */
class TwitchRequests @Inject constructor(
    private val http: OkHttpClient,
    private val auth: DeviceCodeAuth,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val tvLogin: TvLoginStore,
    private val integrityTokens: IntegrityTokenStore,
    private val integrityGrab: IntegrityGrabber,
    private val playback: PlaybackResolver,
    private val videos: VideoPlaybackResolver,
    private val eventSub: EventSubClient,
    private val hermes: HermesClient,
    private val anonymousChat: AnonymousChat,
    private val emotes: EmoteRepository,
    private val minutes: MinuteWatched,
    private val settings: SettingsStore,
    private val history: ChatHistorySettings,
) : CheckRuns {
    override fun begin(): CheckRun = Run()

    /** Who a login belongs to, as far as this check found out. */
    private class Owned(val token: String, val userId: String, val login: String)

    private inner class Run : CheckRun {
        private var offline = false
        private var app: Owned? = null
        private var web: Owned? = null
        /** One was there, but Twitch refused it. */
        private var rejected = false
        /** What must not show in Twitch's words. */
        private val names = CopyOnWriteArraySet<String>()

        override suspend fun check(item: CheckItem): CheckResult {
            if (offline && item != CheckItem.Connection) return CheckResult.skipped(R.string.check_skip_offline)
            when (item.needs) {
                CheckNeeds.Nothing -> {}
                CheckNeeds.Login -> if (app == null) return CheckResult.skipped(if (rejected) R.string.check_skip_login_rejected else R.string.check_skip_login)
                CheckNeeds.WebLogin -> if (web == null) return CheckResult.skipped(R.string.check_skip_web_login)
            }
            val result = try {
                item.change?.let { it.rehearse(http, web!!.token)?.let(CheckResult::fails) ?: CheckResult.works() } ?: look(item)
            } catch (e: CheckFailure) {
                CheckResult.fails(e.trouble)
            } catch (e: NoChannel) {
                CheckResult.skipped(R.string.check_skip_no_channel)
            }
            return result.copy(words = result.words?.let(::withoutNames)?.takeIf { it.isNotBlank() })
        }

        private fun withoutNames(words: String): String = names.filter { it.length >= 3 }.sortedByDescending { it.length }
            .fold(words) { text, name -> text.replace(name, "…", ignoreCase = true) }

        private suspend fun look(item: CheckItem): CheckResult = when (item) {
            CheckItem.Connection -> connection()
            CheckItem.AppLogin -> appLogin()
            CheckItem.WebLogin -> webLogin()
            CheckItem.Integrity -> integrity()
            CheckItem.Follows -> {
                ask { helix.getFollowedChannels(me) }
                CheckResult.works(uiText(R.string.check_follows_detail, followedLive().size))
            }
            CheckItem.Browse -> parts {
                part(R.string.check_name_streams) { public.topStreams().ifEmpty { null } }
                if (app != null) {
                    part(R.string.check_name_top_categories) { helix.getTopGames().data.ifEmpty { null } }
                    part(R.string.check_name_search_categories) { helix.searchCategories("just").ifEmpty { null } }
                    part(R.string.check_name_search_channels) { helix.searchChannels("twitch").ifEmpty { null } }
                }
            }
            CheckItem.Tags -> {
                ask { GqlTagStreams(http).streams("English").streams.ifEmpty { null } }
                CheckResult.works()
            }
            CheckItem.ChannelPage -> {
                val channel = channel()
                parts {
                    part(R.string.check_name_page) { viewer.channelProfile(channel.userLogin) }
                    part(R.string.check_name_similar_channels) { viewer.channelSuggestions(channel.userLogin) }
                    part(R.string.check_name_last_live) { viewer.lastLive(channel.userId)?.also { viewer.lastStreams(listOf(channel.userId)) } }
                    app?.let { me -> part(R.string.check_name_follow_date) { viewer.followedAt(me.userId, channel.userId) ?: "" } }
                }
            }
            CheckItem.ChannelVideos -> {
                val channel = channel()
                parts {
                    part(R.string.check_name_videos) { helix.getVideos(channel.userId) }
                    part(R.string.check_name_clips) { helix.getChannelClips(channel.userId) }
                    part(R.string.check_name_schedule) { helix.getSchedule(channel.userId) ?: "" }
                }
            }
            CheckItem.Live -> live()
            CheckItem.Video -> video()
            CheckItem.Clip -> clip()
            CheckItem.AdFree -> {
                val channel = channel()
                ask { ViewerBenefitsGql(http, webToken).benefits(channel.userLogin)?.takeUnless { it.unknown } }
                CheckResult.works()
            }
            CheckItem.WatchTime -> when (val r = minutes.reachable(channel().userLogin)) {
                is MinuteWatched.Result.Failed -> CheckResult.fails(uiText(R.string.check_watch_time_blocked), r.reason)
                else -> CheckResult.works()
            }
            CheckItem.ChatEvents -> events(ChatRepository.specs(channel().userId, app!!.userId))
            CheckItem.ChatGuest -> {
                val name = channel().userLogin
                var problem: String? = null
                socket({ problem }) { anonymousChat.events(name).onEach { if (it is ChatEvent.Reconnecting) problem = it.reason }.first { it is ChatEvent.Connected } }
                CheckResult.works()
            }
            CheckItem.TwitchEmotes -> {
                var mine = 0
                val result = parts {
                    part(R.string.check_name_emotes) { helix.getUserEmotes(me).also { mine = it.size } }
                    part(R.string.check_name_badges) { helix.getGlobalBadges().ifEmpty { null } }
                    part(R.string.check_name_cheers) { helix.getCheermotes().ifEmpty { null } }
                }
                if (result.state == CheckResult.State.Works) CheckResult.works(uiText(R.string.check_twitch_emotes_detail, mine)) else result
            }
            CheckItem.OtherEmotes -> otherEmotes()
            CheckItem.LiveEvents -> liveEvents()
            CheckItem.Events -> {
                val channel = channel()
                parts {
                    fun name(part: ChannelNowGql.Part): Int = when (part) {
                        ChannelNowGql.Part.Gifts -> R.string.settings_events
                        ChannelNowGql.Part.Leaderboards -> R.string.settings_event_boards
                        ChannelNowGql.Part.Goals -> R.string.events_goals
                        ChannelNowGql.Part.Sponsors -> R.string.settings_event_sponsors
                        ChannelNowGql.Part.Charity -> R.string.check_events_charity
                    }
                    ChannelNowGql.Part.entries.forEach { part(name(it)) { ChannelNowGql(http, webToken).read(channel.userId, setOf(it)).takeIf { listener.heard == null } } }
                }
            }
            CheckItem.EventList -> {
                val book = ask {
                    val text = http.newCall(Request.Builder().url(EventBooks.URL).build()).await { r ->
                        if (!r.isSuccessful) throw TwitchApiException(r.code, "GitHub")
                        r.body.text(EventBook.MAX_BYTES)
                    }
                    EventBook.parse(text)
                }
                CheckResult.works(uiText(R.string.check_event_list_detail, book.giftEvents.size + book.bars.size))
            }
            CheckItem.HypeTrains -> {
                val channel = channel()
                ask { HypeTrainGql(http).current(channel.userId) }
                CheckResult.works()
            }
            CheckItem.Extensions -> {
                val channel = channel()
                ask { ExtensionsGql(http, webToken).installed(channel.userId) }
                CheckResult.works()
            }
            CheckItem.History -> {
                if (!history.prefs.first().loadRecent) return CheckResult.skipped(R.string.check_skip_setting_off)
                val channel = channel()
                ask { RecentMessages(http).fetch(channel.userLogin, limit = 5) }
                CheckResult.works()
            }
            CheckItem.Identity -> {
                val channel = channel()
                ask { viewer.chatIdentity(channel.userLogin) }
                CheckResult.works()
            }
            CheckItem.Whispers -> {
                ask {
                    when (val r = GqlWhispers(http, webToken).threads(count = 5, perThread = 1)) {
                        is WhisperHistoryResult.Ok -> r.value
                        WhisperHistoryResult.NoWebLogin, WhisperHistoryResult.WebLoginRejected -> throw CheckFailure(Trouble(Trouble.Kind.LoginRejected, ""))
                        WhisperHistoryResult.NeedsIntegrity -> throw CheckFailure(Trouble(Trouble.Kind.Integrity, ""))
                        is WhisperHistoryResult.Failed -> throw CheckFailure(Trouble(Trouble.Kind.Unknown, r.reason))
                    }
                }
                CheckResult.works()
            }
            CheckItem.Blocked -> {
                ask { helix.getBlockedUsers(me, max = 100) }
                CheckResult.works()
            }
            CheckItem.Points -> {
                val channel = channel()
                val points = ask { viewer.channelPoints(channel.userLogin) }
                CheckResult.works(uiText(R.string.check_points_detail, points.rewards.size))
            }
            CheckItem.Streak -> {
                val channel = channel()
                ask { viewer.watchStreak(channel.userId) }
                CheckResult.works()
            }
            CheckItem.TakePart -> {
                val channel = channel()
                ask { viewer.viewerPart(channel.userId) }
                CheckResult.works()
            }
            CheckItem.Bits -> {
                ask { viewer.bitsBalance() }
                CheckResult.works()
            }
            CheckItem.Drops -> {
                val channel = channel()
                val drops = ask { DropsGql(http, webToken).run { inventory().also { currentSession(channel.userId) } } }
                CheckResult.works(uiText(R.string.check_drops_detail, drops.inProgress.size, drops.available.size))
            }
            CheckItem.Shouts -> shouts()
            CheckItem.OwnEvents -> topics(web!!.userId.let { listOf(LiveTopics.userPoints(it), DropEvents.topic(it), GqlShouts.topic(it)) }, auth = true)
            CheckItem.Moderated -> CheckResult.works(uiText(R.string.check_moderated_detail, ask { helix.getAllModeratedChannels(me) }.size))
            CheckItem.ModTools -> parts {
                part(R.string.check_name_chat_modes) { helix.getChatSettings(me, me) }
                part(R.string.check_name_shield_mode) { helix.getShieldMode(me, me) }
                part(R.string.check_name_bans) { helix.getBannedUsers(me) }
                part(R.string.check_name_blocked_terms) { helix.getAllBlockedTerms(me, me, max = 100) }
                part(R.string.check_name_unban_requests) { helix.getUnbanRequests(me, me) }
                part(R.string.check_name_vips) { helix.getAllVips(me, max = 100) }
                part(R.string.check_name_mods) { helix.getAllModerators(me, max = 100) }
                part(R.string.check_name_pinned_message) { helix.getPinnedChatMessage(me, me) ?: "" }
            }
            // On the user's own channel, about themselves: the one record everyone may read.
            CheckItem.UserLogs -> web!!.userId.let { mine ->
                ask { viewer.modUserLogs(mine, mine) }
                CheckResult.works()
            }
            CheckItem.StreamTools -> {
                val earns = earns()
                parts {
                    part(R.string.check_name_stream_info) { helix.getChannelInformation(me) }
                    // Twitch has these for affiliates and partners only.
                    if (earns) {
                        part(R.string.check_name_polls) { helix.getPolls(me) }
                        part(R.string.check_name_predictions) { helix.getPredictions(me) }
                        part(R.string.check_name_rewards) { helix.getCustomRewards(me) }
                        part(R.string.check_name_ads) { helix.getAdSchedule(me) ?: "" }
                    }
                }
            }
            CheckItem.ChannelEvents -> {
                val me = app!!.userId
                val asModerator = mapOf("broadcaster_user_id" to me, "moderator_user_id" to me)
                val all = StreamEvents.specs(me) + ChannelChanges.specs(me, me) + ModTypes.all.map { (type, version) -> SubscriptionSpec(type, version, asModerator) }
                val earns = earns()
                events(all.distinct().filter { spec -> earns || EARNERS_ONLY.none { spec.type.startsWith(it) } })
            }
            CheckItem.Follow, CheckItem.ClaimBonus, CheckItem.Redeem, CheckItem.PowerUps, CheckItem.ShareStreak, CheckItem.Cheer, CheckItem.ExtensionBits, CheckItem.ExtensionIdentity, CheckItem.ClaimDrop,
            CheckItem.ChangeIdentity, CheckItem.VideoViewed, CheckItem.DeleteMessage, CheckItem.ReadShouts, CheckItem.SendShouts,
            CheckItem.ShareResub, CheckItem.Predict, CheckItem.Vote, CheckItem.GiveToGoal, CheckItem.JoinRaid,
            -> error("A change is rehearsed")
        }

        // ---- Logins ------------------------------------------------------------------------------------------------

        private suspend fun connection(): CheckResult {
            try {
                popular = ask { public.topStreams().ifEmpty { null } }
            } catch (e: CheckFailure) {
                offline = e.trouble.kind == Trouble.Kind.Unreachable
                throw e
            }
            return CheckResult.works()
        }

        private suspend fun appLogin(): CheckResult {
            val account = session.account ?: return CheckResult.skipped(R.string.check_skip_login)
            names += listOf(account.login, account.displayName, account.userId)
            val old = session.accessToken()
            var token = old
            var owner = old?.let { owner(it) }
            if (owner == null && old != null) {
                token = session.refreshAfterRejection(old)
                owner = token?.let { owner(it) }
            }
            if (owner == null || token == null) {
                rejected = true
                return CheckResult.fails(uiText(R.string.check_trouble_login), fix = CheckResult.Fix.LogIn)
            }
            app = Owned(token, owner.userId, owner.login)
            val missing = Scopes.missingFrom(owner.scopes)
            val extra = Scopes.requested.filterNot { it in owner.scopes || it in missing }
            return when {
                missing.isNotEmpty() -> CheckResult.partly(uiText(R.string.check_app_login_missing, missing.size), missing.joinToString(), CheckResult.Fix.LogIn)
                extra.isNotEmpty() -> CheckResult.partly(uiText(R.string.check_app_login_extra_missing, extra.size), extra.joinToString(), CheckResult.Fix.LogIn)
                else -> CheckResult.works()
            }
        }

        private suspend fun webLogin(): CheckResult {
            webLogin.awaitLoaded()
            val token = webLogin.token
            if (token == null) {
                return if (app == null) CheckResult.skipped(R.string.check_skip_login)
                else CheckResult.partly(uiText(R.string.check_web_login_none), fix = CheckResult.Fix.WebLogin)
            }
            webLogin.login.value?.let { names += it }
            val owner = owner(token) ?: return CheckResult.fails(uiText(R.string.check_trouble_login), fix = CheckResult.Fix.WebLogin)
            names += listOf(owner.login, owner.userId)
            web = Owned(token, owner.userId, owner.login)
            return if (app != null && app?.userId != owner.userId) CheckResult.partly(uiText(R.string.check_web_login_other), fix = CheckResult.Fix.WebLogin)
            else CheckResult.works()
        }

        private suspend fun owner(token: String): TokenOwner? =
            catching { auth.validate(token) }.orElse { throw CheckFailure(Trouble.of(it)) }

        private suspend fun integrity(): CheckResult {
            val probe = IntegrityProbe(http.readOnly())
            val tv = tvLogin.tokenFor(app!!.userId)
            var tvRejected = false
            if (tv != null) {
                when (val r = probe.ask(TvGqlRouting.ANDROID_TV_CLIENT_ID, tv)) {
                    IntegrityProbe.Result.Passed -> return CheckResult.works(uiText(R.string.check_integrity_tv))
                    IntegrityProbe.Result.LoginRejected -> tvRejected = true
                    IntegrityProbe.Result.Refused -> {}
                    is IntegrityProbe.Result.Failed -> return CheckResult.fails(Trouble(Trouble.Kind.Unknown, r.reason))
                }
            }
            val connect = uiText(if (tvRejected) R.string.check_integrity_tv_rejected else R.string.check_integrity_connect)
            val token = web?.token ?: return CheckResult.partly(connect)
            return when (val r = probe.ask(PlaybackResolver.WEB_PLAYER_CLIENT_ID, token, integrityTokens.current(), integrityGrab)) {
                IntegrityProbe.Result.Passed -> if (tvRejected) CheckResult.partly(connect) else CheckResult.works(uiText(R.string.check_integrity_page))
                // With the TV login's own refusal, connecting it (again) wouldn't help.
                IntegrityProbe.Result.Refused -> if (tv != null && !tvRejected) CheckResult.fails(Trouble(Trouble.Kind.Integrity, "")) else CheckResult.fails(connect)
                IntegrityProbe.Result.LoginRejected -> CheckResult.fails(uiText(R.string.check_trouble_login), fix = CheckResult.Fix.WebLogin)
                is IntegrityProbe.Result.Failed -> CheckResult.fails(Trouble(Trouble.Kind.Unknown, r.reason))
            }
        }

        // ---- What it is tried on -----------------------------------------------------------------------------------

        private var popular: List<Stream> = emptyList()
        private val finding = Mutex()
        private var followed: List<Stream>? = null
        private var tested: Stream? = null

        private suspend fun followedLive(): List<Stream> = finding.withLock { readFollowed() }

        private suspend fun readFollowed(): List<Stream> = followed ?: ask { helix.getAllFollowedStreams(me) }.also { followed = it }

        /** The live channel everything is tried on: one the user follows, else the most watched one. */
        private suspend fun channel(): Stream = finding.withLock {
            tested ?: run {
                val own = if (app == null) emptyList() else catching { readFollowed() }.orElse { emptyList() }
                val stream = own.firstOrNull() ?: popular.firstOrNull() ?: throw NoChannel()
                names += listOf(stream.userLogin, stream.userName, stream.userId, stream.id)
                stream.also { tested = it }
            }
        }

        /** The channel tried on first, then others that are likely to have a video or clip. */
        private suspend fun candidates(): List<Stream> = (listOf(channel()) + popular).distinctBy { it.userId }.take(4)

        private val earning = Mutex()
        private var earnsKnown: Boolean? = null

        /** The user is an affiliate or partner. */
        private suspend fun earns(): Boolean = earning.withLock {
            earnsKnown ?: ask { helix.getUsers(ids = listOf(me)).firstOrNull() }.broadcasterType.isNotEmpty().also { earnsKnown = it }
        }

        // ---- The longer ones ---------------------------------------------------------------------------------------

        private suspend fun live(): CheckResult {
            val stream = catching { playback.live(channel().userLogin) }.orElse { if (it is NoChannel) throw it else throw CheckFailure(Trouble.of(it)) }
            val qualities = stream.variants.size
            if (qualities == 0) throw CheckFailure(Trouble(Trouble.Kind.Changed, "No qualities in the playlist"))
            return when {
                stream.loginRefusal != null -> CheckResult.partly(uiText(R.string.check_live_refused), stream.loginRefusal.toString())
                stream.authenticated -> CheckResult.works(uiText(R.string.check_live_as_you, qualities))
                else -> CheckResult.works(uiText(R.string.check_live_anonymous, qualities))
            }
        }

        private suspend fun video(): CheckResult {
            var locked = false
            for (channel in candidates()) {
                val video: Video = ask { helix.getVideos(channel.userId, type = "archive", first = 2).data }.lastOrNull() ?: continue
                names += video.id
                try {
                    videos.video(video.id)
                    return CheckResult.works()
                } catch (_: VideoPlaybackException.SubscribersOnly) {
                    locked = true
                }
            }
            return CheckResult.skipped(if (locked) R.string.check_video_subscribers else R.string.check_skip_nothing_to_test)
        }

        private suspend fun clip(): CheckResult {
            for (channel in candidates()) {
                val clip: Clip = ask { helix.getChannelClips(channel.userId, first = 1).data }.firstOrNull() ?: continue
                names += clip.id
                if (videos.clip(clip.id).qualities.isEmpty()) throw CheckFailure(Trouble(Trouble.Kind.Changed, "No qualities"))
                return CheckResult.works()
            }
            return CheckResult.skipped(R.string.check_skip_nothing_to_test)
        }

        private suspend fun otherEmotes(): CheckResult {
            val on = settings.emoteProviders.first()
            val checked = emotes.revalidate(null, on) + emotes.revalidate(channel().userId, on)
            if (checked.isEmpty()) return CheckResult.skipped(R.string.check_skip_setting_off)
            val failed = checked.filter { it.failed }.map { it.set.provider }.distinct()
            return partial(failed.map { it.label }, checked.map { it.set.provider }.distinct().size, null)
        }

        private suspend fun liveEvents(): CheckResult {
            val channel = channel()
            // What is on now, and what changes from then on.
            ask { LiveStateGql(http).snapshot(channel.userId) }
            return topics(LiveTopics.channel(channel.userId) + LiveExtraTopics.raid(channel.userId) + LiveExtraTopics.playback(channel.userId), auth = false)
        }

        private suspend fun shouts(): CheckResult {
            val access = ask {
                when (val r = GqlShouts(http, webToken).access()) {
                    is ShoutResult.Ok -> r.value
                    ShoutResult.NoWebLogin -> throw CheckFailure(Trouble(Trouble.Kind.LoginRejected, ""))
                    ShoutResult.NeedsIntegrity -> throw CheckFailure(Trouble(Trouble.Kind.Integrity, ""))
                    is ShoutResult.Refused -> throw CheckFailure(Trouble(Trouble.Kind.NotAllowed, r.code))
                    is ShoutResult.Failed -> throw CheckFailure(Trouble(Trouble.Kind.Unknown, r.reason))
                }
            }
            return CheckResult.works(if (access.canSend || access.hasReceived) null else uiText(R.string.check_shouts_none))
        }

        /** [answer] from a socket that keeps trying by itself; not in time: a failure with [problem], why it can't connect. */
        private suspend fun <T : Any> socket(problem: () -> String?, answer: suspend () -> T): T =
            withTimeoutOrNull(SOCKET_MS) { answer() } ?: throw CheckFailure(Trouble(Trouble.Kind.Unreachable, problem() ?: "No answer in time"))

        /** Whether the website's event socket takes [topics]. */
        private suspend fun topics(topics: List<String>, auth: Boolean): CheckResult = coroutineScope {
            val answers = socket({ (hermes.status.value as? HermesStatus.Waiting)?.reason }) {
                topics.map { t -> async { hermes.topic(t, auth).first { it !is HermesEvent.Message } } }.awaitAll()
            }
            val refused = answers.filterIsInstance<HermesEvent.Refused>()
            partial(refused.map { HermesClient.topicKind(it.topic) }, topics.size, refused.firstOrNull()?.code)
        }

        /** Whether Twitch's official event socket takes [specs]. */
        private suspend fun events(specs: List<SubscriptionSpec>): CheckResult {
            val refused = LinkedHashMap<SubscriptionSpec, String>()
            socket({ (eventSub.status.value as? ConnectionStatus.Waiting)?.reason }) {
                eventSub.subscribe(specs).takeWhile { it != EventSubEvent.Subscribed }.collect { if (it is EventSubEvent.Failed) refused[it.spec] = it.reason }
            }
            val words = refused.entries.groupBy({ it.value }, { it.key.type }).entries.joinToString("; ") { (reason, types) -> "${types.distinct().joinToString()}: $reason" }
            return when (refused.size) {
                0 -> CheckResult.works()
                else -> uiText(R.string.check_events_refused, refused.size, specs.size).let { if (refused.size < specs.size) CheckResult.partly(it, words) else CheckResult.fails(it, words) }
            }
        }

        // ---- Asking ------------------------------------------------------------------------------------------------

        /** The app's clients for one question, on a connection that can only read and hears what Twitch complains about. */
        private inner class Asking {
            val listener = TroubleListener()
            val http: OkHttpClient = this@TwitchRequests.http.readOnly().newBuilder().addInterceptor(listener).build()
            val webToken: () -> String? = { web?.token }
            val helix by lazy { HelixClient(http, BuildConfig.TWITCH_CLIENT_ID, session) }
            val viewer by lazy { ViewerGql(http, webToken) }
            val public by lazy { TwitchPublic(http) }
            /** The user's ID. */
            val me: String get() = app!!.userId
        }

        /** What [question] answers; a [CheckFailure] with what Twitch said when it throws or finds nothing. */
        private suspend fun <T : Any> ask(question: suspend Asking.() -> T?): T {
            val asking = Asking()
            val answer = catching { asking.question() }.orElse { e -> throw CheckFailure(asking.listener.heard ?: (e as? CheckFailure)?.trouble ?: Trouble.of(e)) }
            return answer ?: throw CheckFailure(asking.listener.heard ?: Trouble(Trouble.Kind.Unknown, "Nothing in Twitch's answer"))
        }

        /** Several questions that make up one item: it works as far as they do. */
        private suspend fun parts(questions: suspend Parts.() -> Unit): CheckResult {
            val parts = Parts().also { it.questions() }
            val first = parts.failed.values.firstOrNull() ?: return CheckResult.works()
            if (parts.failed.size == parts.asked) throw CheckFailure(first)
            return partial(parts.failed.keys.toList(), parts.asked, parts.failed.entries.joinToString("; ") { "${it.key}: ${it.value.words}" }).copy(kind = first.kind)
        }

        private inner class Parts {
            val failed = LinkedHashMap<String, Trouble>()
            var asked = 0

            suspend fun part(@StringRes name: Int, question: suspend Asking.() -> Any?) {
                asked++
                try {
                    ask { question() }
                } catch (e: CheckFailure) {
                    failed[AppTexts.get(name)] = e.trouble
                }
            }
        }

        private fun partial(failed: List<String>, of: Int, words: String?): CheckResult {
            if (failed.isEmpty()) return CheckResult.works()
            val detail = uiText(R.string.check_part_fails, failed.joinToString())
            return if (failed.size < of) CheckResult.partly(detail, words) else CheckResult.fails(detail, words)
        }
    }

    /** Nobody is live, or the list of streams didn't load. */
    private class NoChannel : Exception()

    private companion object {
        /** Less than an item gets ([CheckItem.seconds]), so that it can say why. */
        const val SOCKET_MS = 20_000L

        /** Events only affiliates and partners have: Twitch refuses them to everyone else. */
        val EARNERS_ONLY = listOf(
            "channel.poll", "channel.prediction", "channel.channel_points", "channel.custom_power_up", "channel.subscri", "channel.cheer",
            "channel.ad_break", "channel.hype_train", "channel.charity", "channel.bits",
        )
    }
}
