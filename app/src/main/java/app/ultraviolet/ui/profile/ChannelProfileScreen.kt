package app.ultraviolet.ui.profile

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.Video
import app.ultraviolet.twitch.publicapi.ChannelProfile
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.channelextras.ChannelExtrasRow
import app.ultraviolet.ui.channelextras.ChannelMenuButton
import app.ultraviolet.ui.common.BadgeShade
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.ChatLinks
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.LiveBadge
import app.ultraviolet.ui.common.TextTab
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.home.ScheduleReminderBell
import app.ultraviolet.ui.login.GuestLoginRow
import app.ultraviolet.ui.mod.lastLiveText
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.theme.LiveRed
import app.ultraviolet.ui.video.VideoRoute
import coil3.compose.AsyncImage
import app.ultraviolet.ui.common.epochMillis

private enum class ProfileTab(val label: Int) {
    About(R.string.profile_tab_about),
    Suggestions(R.string.profile_tab_suggestions),
    Videos(R.string.profile_tab_videos),
    Clips(R.string.profile_tab_clips),
}

/**
 * A channel's page in the app, in place of its twitch.tv page: banner, picture, name, followers, when it joined and
 * was last live (or that it's live), Watch live / Open chat, Follow, the go-live bell and the channel menu, then
 * About (bio, links, schedule, panels), Suggestions, Videos and Clips (played in the app's video player).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChannelProfileScreen(onBack: () -> Unit, vm: ChannelProfileViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(ProfileTab.About) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ui.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = vm::refresh, enabled = !ui.loading) { Icon(Icons.Default.Refresh, stringResource(R.string.profile_refresh)) }
                    IconButton(onClick = { share(context, vm.login) }) { Icon(Icons.Default.Share, stringResource(R.string.profile_share)) }
                    ui.user?.let { ChannelMenuButton(it, showProfile = false) } // mute, favorite, twitch.tv page...
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item(key = "header") { Header(ui) }
            item(key = "extras") { ChannelExtrasRow(ui.user, ui.stream, showProfile = false) } // tags, follow, go-live bell
            stickyHeader(key = "tabs") {
                PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                    ProfileTab.entries.forEach { t ->
                        TextTab(t.label, selected = tab == t) { tab = t }
                    }
                }
            }
            when {
                ui.notFound -> item(key = "notFound") { Message(stringResource(R.string.profile_not_found, vm.login)) }
                ui.failed -> item(key = "failed") { Message(stringResource(R.string.profile_failed), onRetry = vm::refresh) }
                tab == ProfileTab.About -> about(ui)
                tab == ProfileTab.Suggestions -> suggestions(vm)
                // Twitch lists these to accounts only.
                !vm.loggedIn -> item(key = "logIn") { GuestLoginRow(stringResource(R.string.profile_media_guest), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                tab == ProfileTab.Videos -> videos(vm)
                else -> clips(vm)
            }
            item(key = "end") { Spacer(Modifier.height(24.dp)) }
        }
    }
    // Videos and clips are read when their tab first shows (and once the channel is known).
    val userId = ui.user?.id
    LaunchedEffect(tab, userId) {
        if (userId == null) return@LaunchedEffect
        if (!vm.loggedIn && (tab == ProfileTab.Videos || tab == ProfileTab.Clips)) return@LaunchedEffect
        when (tab) {
            ProfileTab.Videos -> if (!vm.videos.value.loaded && !vm.videos.value.loading) vm.loadVideos()
            ProfileTab.Clips -> if (!vm.clips.value.loaded && !vm.clips.value.loading) vm.loadClips()
            ProfileTab.Suggestions -> if (vm.suggestions.value == null) vm.loadSuggestions()
            ProfileTab.About -> Unit
        }
    }
}

/** Banner with the picture over its corner, the name, followers, joined and last live (or live), and the main buttons. */
@Composable
private fun Header(ui: ProfileUi) {
    val p = ui.profile
    val context = LocalContext.current
    val actions = LocalAppActions.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth()) {
            AsyncImage(
                rememberCrossfadeImage(p?.bannerUrl), null,
                Modifier.padding(bottom = AVATAR / 2).fillMaxWidth().aspectRatio(3f).clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentScale = ContentScale.Crop,
            )
            AsyncImage(
                rememberCrossfadeImage(p?.profileImageUrl ?: ui.user?.profileImageUrl?.ifBlank { null }), null,
                Modifier.align(Alignment.BottomStart).padding(start = 12.dp).size(AVATAR).clip(CircleShape)
                    .border(3.dp, if (ui.live) LiveRed else MaterialTheme.colorScheme.surface, CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text(ui.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (p?.partner == true) Icon(Icons.Default.Verified, stringResource(R.string.profile_partner), Modifier.padding(start = 6.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        val facts = listOfNotNull(
            p?.followers?.let { stringResource(R.string.profile_followers, compactCount(it)) },
            (p?.createdAt ?: ui.user?.createdAt?.ifBlank { null })?.let { at -> epochMillis(at)?.let { stringResource(R.string.profile_joined, AppDateTime.date(it)) } },
        )
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val live = p?.live
        val lastAt = p?.lastBroadcastAt
        when {
            live != null -> LiveNow(live.viewers, live.game, live.title)
            ui.live -> LiveNow(ui.stream?.viewerCount ?: 0, ui.stream?.gameName, ui.stream?.title)
            lastAt != null -> lastLiveText(context, ViewerGql.LastLive(false, lastAt))?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Button(onClick = { actions.watchChannel(ui.login) }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Icon(if (ui.live) Icons.Default.PlayArrow else Icons.AutoMirrored.Filled.Chat, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (ui.live) R.string.profile_watch_live else R.string.profile_open_chat))
        }
        if (ui.loading && p == null && ui.user == null) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

/** What the channel streams right now: LIVE, the viewers and the category, then the stream's title. */
@Composable
private fun LiveNow(viewers: Int, game: String?, title: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        LiveBadge()
        Text(
            listOfNotNull(stringResource(R.string.profile_viewers, compactCount(viewers)), game?.ifBlank { null }).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    if (!title.isNullOrBlank()) {
        Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.about(ui: ProfileUi) {
    val p = ui.profile
    item(key = "bio") {
        Section(stringResource(R.string.profile_about_title, ui.displayName)) {
            val bio = p?.description?.ifEmpty { null } ?: ui.user?.description?.ifBlank { null }
            Text(bio ?: stringResource(R.string.profile_no_bio), style = MaterialTheme.typography.bodyLarge)
            p?.team?.let { Text(stringResource(R.string.profile_team, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
            val socials = p?.socials.orEmpty()
            if (socials.isNotEmpty()) {
                val context = LocalContext.current
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    socials.forEach { s ->
                        AssistChip(
                            onClick = { Browser.open(context, s.url) },
                            label = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Link, null, Modifier.size(18.dp)) },
                        )
                    }
                }
            }
        }
    }
    item(key = "schedule") { Schedule(ui.schedule) }
    items(p?.panels.orEmpty().withIndex().toList(), key = { "panel:" + it.index }) { (_, panel) -> Panel(panel) }
}

@Composable
private fun Schedule(schedule: ChannelSchedule?) {
    val context = LocalContext.current
    Section(stringResource(R.string.profile_schedule), stringResource(R.string.profile_schedule_tz)) {
        schedule?.vacation?.endTime?.let(::epochMillis)?.takeIf { it > System.currentTimeMillis() }?.let {
            Text(stringResource(R.string.profile_vacation, AppDateTime.date(it)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(bottom = 8.dp))
        }
        val segments = schedule?.segments.orEmpty()
        if (segments.isEmpty()) {
            Text(stringResource(R.string.profile_schedule_none), style = MaterialTheme.typography.bodyMedium)
        }
        segments.forEach { s ->
            val start = epochMillis(s.startTime) ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    AppDateTime.dayAndDate(context, start) + " · " + AppDateTime.time(context, start) +
                        (s.endTime?.let(::epochMillis)?.let { " – " + AppDateTime.time(context, it) }.orEmpty()),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (s.canceledUntil != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
                val line = listOfNotNull(s.title.ifBlank { null }, s.category?.name?.ifBlank { null }).joinToString(" · ")
                if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (s.canceledUntil != null) Text(stringResource(R.string.profile_schedule_cancelled), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            // "Remind me" (ScheduleReminders), for streams still to come.
            if (schedule != null && s.canceledUntil == null && start > System.currentTimeMillis()) {
                ScheduleReminderBell(schedule.broadcasterId, schedule.broadcasterLogin, schedule.broadcasterName, start, s.title)
            }
            }
        }
    }
}

/** An about panel: its image (opening its link), title and text (Markdown, simply drawn). */
@Composable
private fun Panel(panel: ChannelProfile.Panel) {
    val context = LocalContext.current
    val link = panel.linkUrl
    Section(panel.title) {
        panel.imageUrl?.let { url ->
            AsyncImage(
                url, panel.title,
                Modifier.padding(bottom = 8.dp).widthIn(max = PANEL_IMAGE_MAX).fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .then(if (link != null) Modifier.clickable { Browser.open(context, link) } else Modifier),
                contentScale = ContentScale.FillWidth,
            )
        }
        panel.description?.let { Text(panelText(it, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyMedium) }
        if (panel.imageUrl == null && link != null) {
            TextButton(onClick = { Browser.open(context, link) }) { Text(link, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Live channels Twitch suggests on this one's page; a tap opens the stream. */
private fun LazyListScope.suggestions(vm: ChannelProfileViewModel) {
    item(key = "suggestions") {
        val list by vm.suggestions.collectAsStateWithLifecycle()
        val failed by vm.suggestionsFailed.collectAsStateWithLifecycle()
        val actions = LocalAppActions.current
        val shown = list
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            when {
                shown == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                failed && shown.isEmpty() -> Message(stringResource(R.string.profile_load_failed), onRetry = vm::loadSuggestions)
                shown.isEmpty() -> Message(stringResource(R.string.profile_suggestions_none))
                else -> shown.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clickable { actions.openChannel(s.login) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            rememberCrossfadeImage(s.profileImageUrl), null,
                            Modifier.size(44.dp).clip(CircleShape).border(2.dp, LiveRed, CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(s.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.title.isNotBlank()) Text(s.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(s.game, stringResource(R.string.profile_viewers, compactCount(s.viewers))).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.videos(vm: ChannelProfileViewModel) {
    item(key = "videoFilters") {
        val filter by vm.videoFilter.collectAsStateWithLifecycle()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            VideoFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { vm.setVideoFilter(f) }, label = {
                    Text(stringResource(when (f) {
                        VideoFilter.All -> R.string.profile_videos_all
                        VideoFilter.Broadcasts -> R.string.profile_videos_broadcasts
                        VideoFilter.Highlights -> R.string.profile_videos_highlights
                        VideoFilter.Uploads -> R.string.profile_videos_uploads
                    }))
                })
            }
        }
    }
    item(key = "videoList") {
        val page by vm.videos.collectAsStateWithLifecycle()
        val ui by vm.ui.collectAsStateWithLifecycle()
        val actions = LocalAppActions.current
        PagedList(page, R.string.profile_videos_none, onRetry = { vm.loadVideos(reset = page.items.isEmpty()) }) { v: Video ->
            MediaRow(
                thumbnail = v.thumbnailUrl.replace("%{width}", "320").replace("%{height}", "180").ifBlank { null },
                badge = videoDuration(v.duration),
                title = v.title.ifBlank { v.id },
                line = listOfNotNull(stringResource(R.string.profile_views, compactCount(v.viewCount)), epochMillis(v.createdAt)?.let(AppDateTime::date)).joinToString(" · "),
                // The app's video player.
                onClick = { actions.openVideo(VideoRoute(VideoRoute.KIND_VIDEO, v.id, vm.login, ui.displayName, v.title.ifBlank { v.id }, v.createdAt, v.viewCount, ui.avatarUrl)) },
            )
        }
    }
    item(key = "videoMore") {
        val page by vm.videos.collectAsStateWithLifecycle()
        NextPage(page) { vm.loadVideos() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.clips(vm: ChannelProfileViewModel) {
    item(key = "clipPeriods") {
        val period by vm.clipPeriod.collectAsStateWithLifecycle()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            ClipPeriod.entries.forEach { c ->
                FilterChip(selected = period == c, onClick = { vm.setClipPeriod(c) }, label = {
                    Text(stringResource(when (c) {
                        ClipPeriod.Week -> R.string.profile_clips_week
                        ClipPeriod.Month -> R.string.profile_clips_month
                        ClipPeriod.AllTime -> R.string.profile_clips_all
                    }))
                })
            }
        }
    }
    item(key = "clipList") {
        val page by vm.clips.collectAsStateWithLifecycle()
        val ui by vm.ui.collectAsStateWithLifecycle()
        val actions = LocalAppActions.current
        PagedList(page, R.string.profile_clips_none, onRetry = { vm.loadClips(reset = page.items.isEmpty()) }) { c: Clip ->
            MediaRow(
                thumbnail = c.thumbnailUrl.ifBlank { null },
                badge = clock(c.duration.toLong()),
                title = c.title.ifBlank { c.id },
                line = listOfNotNull(
                    stringResource(R.string.profile_views, compactCount(c.viewCount)),
                    c.creatorName.ifBlank { null }?.let { stringResource(R.string.profile_clip_by, it) },
                    epochMillis(c.createdAt)?.let(AppDateTime::date),
                ).joinToString(" · "),
                onClick = { actions.openVideo(VideoRoute(VideoRoute.KIND_CLIP, c.id, vm.login, ui.displayName, c.title.ifBlank { c.id }, c.createdAt, c.viewCount, ui.avatarUrl)) },
            )
        }
    }
    item(key = "clipMore") {
        val page by vm.clips.collectAsStateWithLifecycle()
        NextPage(page) { vm.loadClips() }
    }
}

/**
 * A list read a page at a time, in one item (lists here are a page or a few long): the rows, then loading, "none"
 * or a failure with a retry. [NextPage], the item below it, reads the next page.
 */
@Composable
private fun <T> PagedList(page: Paged<T>, none: Int, onRetry: () -> Unit, row: @Composable (T) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        page.items.forEach { row(it) }
        when {
            page.loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            page.failed -> Message(stringResource(R.string.profile_load_failed), onRetry = onRetry)
            page.loaded && page.items.isEmpty() -> Message(stringResource(none))
        }
    }
}

/**
 * Reads the next page when the end of the list shows. A list item of its own: the rows' item is composed as a
 * whole as soon as its top shows, so an effect in there read every page there is, one after the other.
 */
@Composable
private fun <T> NextPage(page: Paged<T>, onMore: () -> Unit) {
    Spacer(Modifier.height(1.dp))
    if (page.more && !page.loading && !page.failed) LaunchedEffect(page.items.size) { onMore() }
}

@Composable
private fun MediaRow(thumbnail: String?, badge: String?, title: String, line: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(THUMB_WIDTH).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            AsyncImage(rememberCrossfadeImage(thumbnail), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (badge != null) {
                LabelBadge(badge, BadgeShade, Modifier.align(Alignment.BottomEnd).padding(4.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A card with an optional title (and summary) over [content]. */
@Composable
private fun Section(title: String?, summary: String? = null, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (title != null || summary != null) Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun Message(text: String, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

/**
 * A panel's Markdown, simply: "# heading" lines bold, "- item" lines bulleted, **bold**, [text](link) and bare links
 * tappable. Anything else shows as written.
 */
internal fun panelText(md: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val links = TextLinkStyles(SpanStyle(color = linkColor))
    md.replace("\r\n", "\n").trim().lines().forEachIndexed { i, raw ->
        if (i > 0) append('\n')
        var line = raw.trimEnd()
        val heading = HEADING.find(line)
        if (heading != null) line = line.substring(heading.value.length)
        BULLET.find(line)?.let { line = "• " + line.substring(it.value.length) }
        if (heading != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(line, links) } else appendInline(line, links)
    }
}

private fun AnnotatedString.Builder.appendInline(text: String, links: TextLinkStyles) {
    var at = 0
    for (m in INLINE.findAll(text)) {
        plain(text.substring(at, m.range.first), links)
        val (label, url, stars, underscores) = m.destructured
        when {
            url.isNotEmpty() -> withLink(LinkAnnotation.Url(url, links)) { append(label) }
            else -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { plain(stars.ifEmpty { underscores }, links) }
        }
        at = m.range.last + 1
    }
    plain(text.substring(at), links)
}

/** [text] with its bare links tappable. */
private fun AnnotatedString.Builder.plain(text: String, links: TextLinkStyles) {
    var at = 0
    for (link in ChatLinks.find(text)) {
        append(text.substring(at, link.start))
        withLink(LinkAnnotation.Url(link.url, links)) { append(text.substring(link.start, link.end)) }
        at = link.end
    }
    append(text.substring(at))
}

private val HEADING = Regex("^#{1,6}\\s+")
private val BULLET = Regex("^\\s*[-*+]\\s+")
/** [label](url), or **bold** / __bold__. */
private val INLINE = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|\\*\\*(.+?)\\*\\*|__(.+?)__")

private fun share(context: Context, login: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, twitchChannelUrl(login))
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

/** Twitch's "3h8m33s" as "3:08:33". */
internal fun videoDuration(twitch: String): String? {
    val m = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$").find(twitch.trim())?.takeIf { twitch.isNotBlank() } ?: return null
    val (h, min, s) = m.destructured
    return clock((h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: 0))
}

private val AVATAR = 84.dp
private val THUMB_WIDTH = 128.dp
private val PANEL_IMAGE_MAX = 420.dp
