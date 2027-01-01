# Ultraviolet: feature reference

The detailed, technical description of every feature: what it does, where it lives in the code and which
Twitch endpoints it relies on. For an overview, see the [README](../README.md); for building and releasing, see
[DEVELOPMENT.md](DEVELOPMENT.md).

## Features

- **Login inside the app** with Twitch's device-code flow: "Log in with Twitch" opens twitch.tv's activation page in
  the app with the code already filled in; sign in there if asked and tap Authorize, and the app finishes by itself.
  One login covers everything: the same sign-in is kept as the twitch.tv web login (see "Ad-free with your Twitch
  account" below; only when it belongs to the account that approved the code), so Turbo, subs, Bits, follows, points
  and drops need no second sign-in. Right after it, still signed in on the same page, a skippable last step has
  Twitch's Authorize tapped once more for the Android TV login (`LoginSetup`, `LoginViewModel.finishSetup`), which
  redeems, claims, follows and cheers are tried with first. The login page's cookies and storage are wiped afterwards. **Use browser
  instead** shows the code to approve in the phone's browser (it always opens in a browser, even when Twitch's own
  app is installed; the app can't keep the browser's twitch.tv sign-in, so that last step then asks to sign in once more, in the app). Google
  and Apple sign-in don't work inside apps: use the Twitch username and password, or the
  browser. The app keeps waiting if the phone closes it in the meantime. The login is stored encrypted with a key
  from the Android Keystore, refreshed and validated (hourly) automatically; an expired or revoked login brings you
  to the login screen with a note, and when a newer version needs permissions the login doesn't have (checked
  against what Twitch reports for it), the start screen offers to log in again in one tap.
- **Several accounts** (`session/AccountSwitcher`, `ui/accounts/`): *Switch account* in the start screen's menu and on Settings' account
  card adds an account, switches or logs one out. Each has its own logins, streaks, watch stats, auto-lurk list, whispers, stream
  info presets and Network list; settings, saved channels, stream reminders and moderation notes belong to the phone. A switch restarts the
  app. Only the account in use gets notifications and is in backups; the logins of the others are renewed weekly.
- **Password managers** fill in the twitch.tv login: it is typed on twitch.tv's own page (`LoginWebView`), which Android's
  autofill reports under that address, and the manifest's `asset_statements` name twitch.tv as the site the login is for.
  Managers that want the site to vouch for the app may ask first or suggest nothing: only Twitch could change that.
- **Not an official Twitch app:** said on the login screen, over the login pages and at the end of Settings
  (`UnofficialNotice`).
- **Continue without login:** watch, read chat (read-only) and browse without a Twitch account, with channels saved
  on the phone instead of follows. Uses Twitch's public web API and anonymous chat; see "Without a login" below.
- **Saved channels** (with or without a login): bookmark a channel to keep it in the **Saved** tab, live ones
  first; add several by name or twitch.tv link. Go-live notifications include them.
- **Start screen:** **Following**, **Browse** and **Moderation** pages; swipe between them or use the floating tab bar
  (bottom by default, top in *Settings › Start screen*), which hides while you scroll down. New installs show the
  tabs' names, others icons only (*Names on the tab bar*). The tab bar's highlight
  slides along with the swipe. Tap your account picture (top bar) to open your own channel; hold it for the menu.
  - *Following:* channels you follow on Twitch (`GET /channels/followed`, all pages, cached 30 min) and channels saved
    on the phone, merged: live ones first (with uptime), then the offline ones. The buttons on top sort (viewers, start time, how
    much you watch them, name, category), filter (your groups, categories, languages, or a search in names, titles, categories
    and tags) and put the page under headers (`ui/home/FollowingView.kt`). The order is kept, a filter isn't. **Groups** of
    channels are your own, stay on the phone and are in backups (`channels/ChannelGroups.kt`).
  - *Catch up* (on Following, with a login): the best clips of your channels since you last watched each (at most 14 days),
    played one after another. Three clips a channel, five after more than three days away, each moment once; seen ones don't come back.
    "Last watched" is noted after 3 minutes, along with the watch stats and only while those are on (`clips/`).
  - *Browse:* search channels and categories, top categories (tap for that category's live streams), top live streams,
    and *For you*: live channels you don't follow in the categories your live follows are streaming in (Helix has
    no recommendations endpoint, so this is what "recommended" means here). Guests get the top streams and open by name.
    Channel results are ranked (`ui/home/ChannelRanking.kt`): the name typed in full first, then by followers,
    Partner status (shown as a tick), being live and how well the name matches. Follower counts come from Twitch's
    website API; if that fails, Partner status from Helix still counts. The app creator's channel is on top with an
    "App developer" badge while the box is empty or the typed letters begin its name (off in *Settings › Creator support*).
  - *Moderation* (the moderation screen) appears when you moderate a channel that was live in the past 14 days (live
    now, or a past broadcast in that time) or streamed yourself in that time; checked at most once a day. Channels
    with past broadcasts turned off only count while live. Menu › Moderation always works.
  - Hold a stream card (or its ⋮) for *Add to multi-view*; with streams picked, a "Watch N together" button opens
    the multi-view (also in the menu).
  - Pinch the lists (and the emote picker) to show more or fewer columns; the size is remembered.
  - Tap the tab you are on (page or category) to go back to the top of its list.
  - Pull to refresh or the refresh button; lists reload every 2 minutes while shown. Stream previews are cached per
    refresh (Twitch's preview URL never changes, and the image cache would otherwise keep showing an old one), so a
    refresh, or coming back after 5 minutes, loads fresh previews without reloading the lists.
- **Tags:** stream cards show three of a stream's tags and "+N"; the channel screen shows all under the title (and
  in the landscape info overlay). Tapping a tag anywhere (cards on every page, a category, the channel screen) opens
  Browse searching **live streams with that tag** ("Tagged X ✕" under the search field; back or ✕ leaves it).
  Helix can't filter streams by tag, so this asks Twitch's own tag directory (`twitch/gql/GqlTagStreams.kt`:
  gql.twitch.tv `streams(options: { freeformTags })`, the website's public client ID, no login, the 30 most watched;
  further pages need Twitch's integrity token, so there are none). If that fails, Helix `GET /search/channels?
  live_only=true` with the tag as the query, keeping channels that carry the tag (logged in); else the streams
  already loaded. The page says which source answered (`ui/home/TagSearch.kt`).
- **Channel pages:** the ⋮ on the channel screen and on stream cards opens the channel's twitch.tv page (about,
  schedule, videos, clips) inside the app, as the mobile (m.twitch.tv) or desktop site (www.twitch.tv with a desktop
  browser identity). Not logged in; cookies and storage are wiped when it opens and closes; video in the page is
  blocked (it would cost data and play over the app's player); links to other sites open in the browser.
- **Intro and tips:** a fresh install opens with a five-page intro (start screen, watching, chat, settings; Skip ends
  it, Settings › Appearance shows it again). A tip sits at the end of the Following and Browse lists, a new one each
  app start, with Next tip and Hide tips (Settings › Appearance › Tips). `ui/onboarding/`, `onboarding/`.
- **Language:** follows the phone; Settings › Appearance › Language picks another one for the app alone. Android 13 and
  later keep that choice per app and show it in their own settings, below that the app keeps it (`language/AppLanguage.kt`).
  A text that isn't translated yet shows in English. The debug log and report, the technical reason inside an error and
  sentences that come from Twitch stay as they are.
- **Motion:** screens slide over each other as cards; a channel comes in as two (player from the top, chat from the
  bottom) and leaves the same way, or shrinks into the mini player, which slides off over the nearer edge when closed.
  List items move to their new places, previews, avatars and box art fade in, banners fade and the space around them
  glides, poll and hype train bars move to their new values. 150-360 ms; with Android's *Remove animations* (or an
  animator scale of 0) everything jumps to its end (`ui/common/Motion.kt`, `ui/common/Leaving.kt`,
  `ui/nav/NavMotion.kt`).
- **Follow / unfollow:** a Follow button on the channel screen and in stream card menus; unfollowing asks first. The
  follow state comes from Helix (`GET /channels/followed?broadcaster_id=`). Helix has had no follow/unfollow endpoint
  since 2023, so changes go through Twitch's website API (gql.twitch.tv) with the twitch.tv web login
  (`twitch/gql/GqlFollows.kt`). **As of 2026-11-25 Twitch answers those requests with "failed integrity check"**: it
  only accepts follows from its own website and apps, which compute an integrity token a third-party app can't. With
  Settings › Experimental › *Grab integrity tokens automatically* (on by default) a refused follow, unfollow, bonus
  claim, redeem, drop claim or whisper-history read is sent once more with the token Twitch's own front page makes,
  loaded out of sight (attached invisibly to the app's window when it is on screen, so the page isn't throttled;
  `playback/IntegrityGrabber.kt`). When that is refused too, the app offers **Follow on Twitch's page**: the
  channel's twitch.tv page in the app, signed in with your twitch.tv web login *for that page only*, where you tap
  Twitch's own Follow button (the app clicks nothing and reads nothing in the page). The `auth-token` cookie is put
  into the WebView's cookie store after wiping it and wiped again when the page closes (a marker file makes the
  next app start wipe it if the app died meanwhile; `websession/WebSessionPages.kt`). Back in the app, the follow
  is checked again with Helix and the button, lists and the channel's follower emotes follow. Also offered: the
  browser, or saving the channel on the phone.
- **Watching:** native video player (Media3 ExoPlayer) with quality choice, audio-only, picture-in-picture (in the
  video's own aspect ratio), background audio with lock-screen controls, a volume slider, and a landscape layout
  with chat beside the video. A **mini player** keeps the stream going over the rest of the app after leaving its
  channel; pull the video down to send it there, push it off the left or right edge to close it. **Stream info** (title, category, tags, follow, stats) folds away
  with a swipe up, between player and chat or on the video, leaving a one-line strip (portrait) to pull or tap back
  down; in landscape it lies over the top of the video and a swipe down / up on the video shows / hides it. Swiping
  down on the video while the info is shown still goes to the mini player. The same swipe carried on folds the **event bars** over the
  chat too; started on those, it takes them first. Remembered per orientation, or always shown or folded when a channel opens
  (Settings › Playback, Live events; `settings/PanelFolds.kt`, `ui/channel/StreamInfoSwipes.kt`, `StreamInfoPanel.kt`).
  **Focus** (gear menu, and the multi-view's ⋮) leaves only the video, the chat and what they need; it is
  one switch for both. A paused stream resumes at live. The video keeps its own aspect
  ratio everywhere (or fills / stretches, Settings › Player controls), with pinch-to-zoom in fullscreen; in landscape it
  stays clear of the camera cutout. **Gestures** on the video are configurable (tap = controls, double tap = chat,
  triple tap = clip by default); in landscape a swipe left on it shows the chat and one right hides it; and **clips** can be made, copied, shared and saved from the player. A **default
  quality for Wi-Fi and for mobile data** applies when a stream starts and when the network changes.
  **Volume and quality stay with each channel** (`channels/ChannelPlayback.kt`; Settings › Playback switches it off), and the volume goes
  up to 300%: above 100% the app makes the sound louder itself and holds loud moments back (`playback/BoostLimiter.kt`).
- **Switching streams** (`ui/channel/StreamSwitcher.kt`): a list in the player with the channel watched before, the followed (or
  saved) channels that are live and more in the same category. A panel over the video in fullscreen, which opens by itself
  when a stream ends there; fullscreen stays on. Also a gesture ("Switch stream").
- **Bad connections:** losing the network doesn't stop the stream: it plays on from its buffer, says "No
  connection" / "Reconnecting…", and continues when the network is back; an expired stream link is renewed by
  itself. After an ad break or a reconnect it skips or jumps back to live instead of catching up for minutes (see
  "Latency").
- **Multi-view:** up to four streams at once in a grid, one large with the others beside it, or stacked; tap one to
  hear it, hold it to rearrange. Each has its own player (ads cut, low latency, catch-up); the others play in at
  most 720p. The chat button adds the chats of all of them, together (each message in its stream's frame colour)
  or one at a time, with a box that writes to the stream you're hearing or any other.
  **Groups** (⋮) keep streams, layout, sound and delays under a name. **Line up streams** (⋮) plays all of them equally far
  behind live, as far as the slowest needs; − and + on a stream move it by half a second, up to 12 s, for streamers whose own delay
  differs (`twitch/playback/StreamLineUp.kt`).
- **Low latency and catching up:** 1-1.5 s behind the broadcaster in Twitch's low-latency mode when the connection
  holds it, further out (and with more buffer) as soon as it stalls or the video arrives late, so it doesn't stall
  again; back closer only after minutes without trouble ("Adapt to connection" and "Lowest latency" in Settings ›
  Player). When playback falls behind it speeds up in proportion (stepless, up to a maximum of 1-1.5× set in
  Settings) until it's back, without a reload. **Info boxes** under the
  video (above chat in landscape) show latency, how far behind, catch-up speed, buffer and quality. A refresh
  button and a low-latency switch are in the player; see "Latency" below.
- **Lurk mode:** muted, lowest quality, video folded away so chat gets the room; in the mini player a small pill.
  Leaving the app without a window, or turning the screen off, goes on in the lowest quality with sound until you are back; audio only
  stays audio only (*Settings › Picture-in-picture & background › Leaving the app without a window*).
- **Chat:** live chat over Twitch EventSub with badges, Twitch emotes (animated too), mentions highlighted, replies,
  and subs, gifts, raids, announcements and watch streaks as dismissible cards. Send messages and replies
  (swipe a message right, or long-press it). Pinch the chat to change its text size. Tap a name for the user card, a badge for what it is. Shared Chat, channel points,
  reconnecting and the look of chat: see "Chat" below.
- **Translate:** hold a message › *Translate* shows the translation under it, made on the phone with Firefox's engine and Mozilla's
  language files (downloaded once each, after a tap). Tap the translation to correct the language, copy, or hide it. The language
  to translate to and the downloaded ones are in Settings › Chat. See [translation.md](translation.md). `translate/`.
- **Chat history:** a channel opens with its recent chat, from the app's own log on the phone and from
  recent-messages.robotty.de (see "Chat history" below).
- **7TV, BTTV and FFZ emotes** in chat (animated, wide and zero-width ones too), an emote picker grouped into
  Favorites, Recently used, Most used, this channel, other channels and global, with search, and emote name
  suggestions while typing (or after `:`), best matches first: the whole name, names starting with the word, a
  word inside a name ("wait" for KEKWait), names that fit but for their numbers ("moons" for moon2S, "head4" for
  4Head, "based" for B4SED, "five head" for 5Head), then anywhere in the name; after `:` and in the picker's search also
  word starts ("fgm" for FeelsGoodMan), meanings ("laugh" for KEKW), typos and letters in order
  (`twitch/emotes/EmoteMatch.kt`). What you send in this channel comes soonest, then what you send anywhere, lately
  or as a favorite, what you picked before for the same letters, and what this chat uses, right now and over time; old
  use fades (`EmoteHabits.kt`). Names split by the keyboard are found too ("feels good"), a
  lone `:` lists your usual ones, `:kekw:` turns into the emote, and after an emote the row offers it again, what you
  usually send after it, and overlay emotes (`emotes/EmoteAutocomplete.kt`). Tap an emote in chat
  for its details. Only emotes you can use in the
  channel are offered; see "Emotes" below. Each service can be turned off in Settings.
- **Ad blocking (optional) with Support mode:** Settings › Playback › Block ads takes Twitch's stitched-in ads out of the
  stream. An ad break plays on from an ad-free copy of the stream, or from the stream's own recording (about 20 s
  behind live), whichever Twitch has; only with neither does the player wait, with a countdown. Past broadcasts with ads
  built in play without them. Tap the heart on a channel's player to put it in
  Support mode: its ads play as usual.
- **Go-live notifications:** optional. The app checks every 15, 30 (default), 60 or 120 minutes with WorkManager:
  one Twitch request per 100 channels, only with a network and not on low battery, no alarms, wake locks, foreground
  service, Firebase or Play Services. Without a push server they arrive up to one interval late, and later in battery
  saver or Doze. Quiet hours either keep checking without notifying, or skip the checks (least battery; auto-lurk waits too, channels still
  live afterwards are announced then). The bell on a channel screen mutes that channel. *Advanced*: all channels or
  favorites only (channel ⋮ › Favorite for notifications; favorites get their own heads-up notification type and
  may break through "No notifications" quiet hours), categories that don't notify, and a 1/3/6 h cooldown so a
  restarted stream isn't announced twice (`notify/GoLiveFilter.kt`).
- **Buttons on live notifications** (go-live, category and title alerts; `notify/LiveActions.kt`): *Lurk* (background, muted, lowest
  quality, until the stream ends; with a login), *Listen* (sound only, with the media controls) and *Multi-view* (added
  for later). None opens the app. The streamer's picture is shown beside the text.
- **Settings › Debug:** a report to share (Android share sheet, as a text file) or copy: app and device, settings that
  aren't secret, playback stats, the last crash and the recent app log. Tokens, URL query strings, e-mail and IP
  addresses are taken out (`debug/Redactor.kt`). Code anywhere can add to the log with
  `DebugLog.log(tag, message)` / `warn` / `error(tag, message, throwable)` (`debug/DebugLog.kt`, 500 entries in
  memory).
- **Settings › Changelog:** what changed in each version, newest first, readable offline. The build packs `CHANGELOG.md` with the
  waiting `changelog.d/` fragments into the app (`packageChangelog` in `app/build.gradle.kts`; parsed by `update/Changelog.kt`).
  "Developer" sections are left out.
- **Settings › Twitch check:** one tap tries what the app needs from Twitch with the user's logins (follows, playback, chat
  and its events, emotes, points, streaks, drops, Shouts, moderation, the stream manager) and lists what works, what works
  with limits and what doesn't, with Twitch's own words. Results can be shared or copied; they have no account or channel
  names in them. It changes nothing on the account: reads go through a client that lets no change leave the phone, and
  follows, claims, redeems, cheers and the like are only rehearsed, in a form Twitch checks but can't carry out
  (`check/TwitchRequests.kt`, `twitch/check/SafeRequests.kt`). It also tells whether Twitch's integrity check is passed.
  A feature with a new Twitch request gets a line in `check/CheckItem.kt`; a new mutation goes in `AccountChange`.
- **Happy New Year** (`ui/newyear`): confetti, fireworks and a greeting for the first 12 seconds of a new year on the phone's
  clock, while the app is open. Only drawn, so touches go through, and clipped out of every video picture.
- **Links:** twitch.tv/<channel> links open in the app once allowed in *App info › Open by default*. Twitch pages
  that aren't channels (login, twitch.tv/activate, settings, …) go on to the browser.

See `docs/HANDOFF.md` and `docs/handoff/` for the current state.

### Moderating

In channels where you are a moderator (or your own), the channel screen grows mod tools: tap a name for the user
card, swipe a message right to reply or left for what you can do about it (delete, warn, ban, timeouts), long-press for more
(pin to chat, and "Ban everyone who sent this" for bot waves). A pinned message shows over the top of chat with
Unpin and Keep pinned longer; EventSub has no event for pins, so the app reads the pin (Helix) when the channel opens and again whenever Hermes' `pinned-chat-updates-v1` says it changed, and every 20 s only while that topic isn't delivering (viewers get theirs from Hermes, see Chat). A mod bar above the chat box switches chat modes and shield mode, clears chat,
opens the moderation view, and warns about raids and bot floods with a lockdown button. Moderator commands (`/ban`, `/timeout`,
`/slow`, ...) work in the chat box.

- **Nothing happens by accident** (`ui/mod/ModQuestions.kt`): everything that acts on a person, a message or the whole channel
  asks first, with what it will do and for which channel. That goes for shield mode, every chat mode, lockdown, clearing
  chat, deleting, timeouts, bans, unbans, warnings, marking as suspicious, unpinning, blocked terms, VIPs and moderators, from buttons
  and from chat commands. Two taps on the same button (*Tap again*) decide a held message. Without a question: the Undo right
  after an action, announcements, and stopping a raid.
- **The moderation view** (`ui/mod/ModView.kt`): *Menu › Moderation* lists the channels you moderate, and each has a page with the mod
  bar and six tabs; the same tabs open over a channel's chat from the mod bar.
  - *AutoMod queue*, *Unban requests* (waiting, approved, denied, with who decided and their note) and *Suspicious users*
    (monitored, restricted, possible and likely ban evaders, banned in channels that share bans).
  - *Mod log*: who did what to whom and for how long, chat modes, shield mode, blocked and permitted terms, AutoMod's holds and
    decisions, its settings, warnings read, suspicious users. Kept 60 days (at most 20,000 entries), with chips for people, messages, AutoMod and the channel.
  - *Deleted messages*, with who removed them (`mod/RemovedMessage.kt`), and the *Chat log* with a search over words and names.
  - A tap on an entry opens the user card, on the page too.
- **The user card:** account and follow age, what is suspicious about them, their ban (own channel), timeouts, ban, unban, warn, mark as
  suspicious (also `/monitor` and `/restrict`), your private notes, what the mod log says about them, and Twitch's own record of them in
  the channel: every message with those deleted, AutoMod's holds, actions and moderators' comments (`viewerCardModLogs`, with
  the twitch.tv login). Without it: the messages kept on the phone.
- **In chat**, deleted messages stay readable for moderators whatever *Deleted messages* is set to (the blurred style still takes a tap), and a red line over
  the messages of suspicious users says why.

*All queues* on top of the channel list (`mod/AllQueues.kt`, `ui/mod/AllQueuesScreen.kt`) has
the held messages, unban requests and suspicious users of all of them in one list, newest first; it listens to up to 35
channels while it is open, your own and the live ones first.

Twitch gives apps no list of a channel's past mod actions, held messages or deleted messages, so the app keeps what it hears while
the channel (or its moderation page) is open: messages for 14 days (at most 200,000), the mod log for 60. Opening the page also reads the last
chat messages from the recent-messages service, if that is on. Notes stay on the phone.

### Chat history

Twitch keeps no chat history for apps. Three sources fill the gap, merged by message ID and in time order, all on
by default and switchable in Settings › Chat history:
- **On the phone** (`chat/ChatLog.kt`, Room, `chat_log.db`): the messages the app showed, at most 10,000 per channel,
  150,000 in all, for 7, 30 (default) or 90 days, with the sender so the user card can list someone's messages.
  Never sent anywhere.
- **recent-messages.robotty.de** (`core/twitch/.../chat/RecentMessages.kt`): a third-party logger (also used by
  Chatterino) that keeps up to 800 lines of the last 24 hours of channels people use it for. It learns which channel
  is opened and the phone's IP address, never the login.
- **A chat log service** (`core/twitch/.../chat/ChatLogArchive.kt`): any justlog / rustlog instance, logs.ivr.fi by
  default (the address can be changed). Asked only by *Load earlier messages*, once the phone's log has nothing older:
  its `/list` of days for the channel, then `/channel/<login>/<y>/<m>/<d>?raw&reverse&limit=200&offset=…`, day by day.
  Only channels that service logs have anything there.

A channel opens with 150, 300, 500 (default) or 800 earlier messages. *Load earlier messages* at the top of a
channel's chat (`ChatHistory.earlier`, `EarlierCursor`) adds 200 older ones per tap; the chat then keeps those on top
of its usual 2,000 lines (up to 8,000 more).

### Chat

- **User card** (tap a name; `ui/chat/`): account age, follow age, their messages here (the phone's log, this
  session and recent-messages; Twitch has no history API) drawn like chat, with badges and Twitch / 7TV / BTTV / FFZ
  emotes (animated) from the channel each was sent in (`ui/chat/CardHistory.kt`; the moderator's card too), mention, reply to the last message, copy the name, open
  their channel, block/unblock (Helix, scope `user:manage:blocked_users`), report (opens twitch.tv: Twitch has no
  report API). How long someone has followed comes from Twitch's website API (`publicapi/ViewerGql.kt`): Helix
  only tells moderators. Moderators keep their own card with these actions added.
- **In step with the video** (Settings › Chat, on; `chat/ChatInStep.kt`, core `playback/ChatDelay.kt`): when the stream
  runs 3 s or more further behind than usual (about 20 s while an ad break is filled from the recording), chat waits by as
  much, with a note over it and *Show now*. Never where you moderate, and your own messages and notes aren't held.
- **Slow mode and sent messages** (`ui/channel/SendButton.kt`): the send button counts down until you can write again;
  with nothing typed it brings back one of your last 20 messages (in memory only; up and down on a keyboard).
- **No accidental doubles** (`chat/SendGuard.kt`): the same message twice in a row to the same chat within 30 s is only sent after
  a question; also `/me`, announcements, multi-view and whispers, and when the first try may have arrived despite an error.
- **Shared Chat:** messages from the other channels carry their source channel, message ID and badges
  (EventSub `source_*`, IRC `source-room-id`/`source-id`/`source-badges`); they are marked with that channel and
  use its badges; deletions naming the source message apply. The banner's channel list comes from Helix
  `GET /shared_chat/session` and EventSub `channel.shared_chat.begin/update/end`; without a login, from the
  channels messages arrive from live, until those are quiet for 5 to 10 minutes. Messages from the history never
  count, so an earlier Shared Chat brings up no banner (`chat/SharedChatPresence.kt`).
- **Events:** `channel.chat.notification` (and IRC USERNOTICE for guests and history) become cards; watch streak
  milestones are IRC `viewermilestone` (Twitch shows them when a viewer shares one). A notice Twitch sends without a
  sentence gets one from `NoticeKinds.fallbackText`. The recent-messages service's notices show as cards among the
  earlier messages too, also in the multi-view (`ui/multi/MultiHistory.kt`), as do the log service's under "Load earlier
  messages". Chat mode changes (EventSub `channel.chat_settings.update`; IRC NOTICE for guests) and what
  became of your own held message are plain lines. On your own channel, polls, predictions, every redemption and every
  power-up come from EventSub (broadcaster scopes).
- **Power-ups:** the ones sent with a message (highlight, sub-only, message effect, Gigantify, which draws the last emote
  big) are a label over it; the others (on-screen celebration, emote unlocks, a channel's own power-ups) and points given
  to a community goal are rows of their own with their price in Bits or points, stacked ×N.
- **Polls, predictions, hype trains, raids out and shoutouts** also get a card in chat (core `live/LiveEventCards.kt`):
  a start and a result each, not every vote, plus a hype train's levels and a raid's announcement; so do pinned messages.
  Settings › Chat › **Polls and hype trains in chat** (on) turns the ones that have a banner off; shoutouts stay.
- **The app's own notes** (Settings › Chat): on opening a chat (off), the connection while in one, chat mode changes. **Subs, gifts and
  raids** and **redeemed rewards** have switches as well; announcements and what someone wrote with a sub stay.
- **Everything else that happens** is a small row in chat, with a switch per group in Settings › Chat (all on):
  - **Follows, ads and stream changes in chat:** ad breaks, stream up and down, title and category, goals, reward changes
    (Hermes `video-playback-by-id`, `broadcast-settings-update`, `creator-goals-events-v1`, `community-points-channel-v1`;
    core `live/ChannelEventCards.kt`) and 7TV emote changes, in any channel; follows where the user is the owner or a
    moderator; subs at once, subs that ended, redemptions done or refunded and charity campaigns on the own channel
    (EventSub, `live/ChannelActivity.kt`, core `stream/ChannelChanges.kt`).
  - **Moderation in chat:** who was timed out (how long) or banned, from IRC's CLEARCHAT. Where the user moderates, the mod
    log's words instead (also who changed a chat mode, cleared chat or started a raid), held messages and their decision, unban
    requests, suspicious users, warnings read, Shield Mode and AutoMod settings (core `moderation/ModEventCards.kt`).
  - **Channel points you earn in chat:** from the user's own points topic (twitch.tv login).

  Follows and timeouts in a row share one row (`NoticeStacks`). A sub known from EventSub gives way to chat's own notice
  when the viewer shares it. Shared Chat says who joins and leaves. Whispers stay in their own inbox.
- **Live events for every viewer** (Settings › Live events, on; `live/`, `twitch/live/`): polls, predictions, hype
  trains and the pinned message show as banners over the chat of any channel (× or a swipe to the side dismisses
  them), with the result for a while after a poll or prediction ends; redemptions without text join the chat as rows that stack (×N), also in
  the multi-view chat, and reward names seen there label messages sent with a reward. Twitch's API offers none of
  this to viewers, so it comes the way twitch.tv gets it: its **Hermes** socket (`wss://hermes.twitch.tv/v1`, the
  old PubSub topics `polls`, `predictions-channel-v1`, `hype-train-events-v1`, `pinned-chat-updates-v1`,
  `community-points-channel-v1`; all accepted anonymously when tried), one connection for the app while chat is
  open, plus the website's GraphQL for what is already running when you join. Unofficial: if Twitch refuses a
  topic, that banner just doesn't appear (Settings › Debug, tag `live`, says why). With the twitch.tv login the
  socket also signs in, which the user's own points topic (`community-points-user-v1`: points earned, bonus ready)
  requires; the channel points row uses it (`LiveChannelEvents.userPointsFeed()`, see Channel points).
- **Event bars** (Settings › Live events, a switch per kind; `events/`, `ui/events/`, core `events/`): one strip over the chat with
  a page for each thing that is on: Twitch's gift sub event (level, gifts left), sponsors, charity drives, goals, leaderboards.
  It turns by itself every 12 seconds; × closes a page for two days, a tap opens **What's on** (also in the ⋮ menu) with
  everything there is. The multi-view has one strip for all its channels, each page with the channel's name in its colour; the
  strip and the live banners fold away there with a swipe up too (`ui/events/EventsRoom.kt`, one per channel). Numbers come from the website's GraphQL and the topic `promo-train-events-v1`. Names, looks and whole new bars
  come from **`events/events.json`** in this repository, read every 30 minutes at most, so a new event needs no app update
  ([how to write it](../events/README.md)). It can also switch a built-in part off.
- **Hype train kinds** (`ui/live/HypeTrainUi.kt`): Golden Kappa, Treasure, Mythic, Community, Treasure Chest and shared trains by
  name, gift subs left, discount, record; a tap shows conductors and rewards. A train about to start has a bar of its own.
- **Extensions** (`extensions/`, `ui/extensions/`, core `extensions/`): the channel's panels, components and overlays run in a page
  of the app that does for them what twitch.tv does (their token, channel, theme, Twitch's PubSub). The page has web storage of its own and no
  login; following, using Bits and sharing the user ID happen in the app, each after a question.
- **Taking part** (`ui/part/`, core `publicapi/TakePart.kt`; twitch.tv login, in the single stream's and the multi-view's
  chat, not on your own channel): a tap on a **prediction**'s outcome asks how many channel points to put on it (with the
  estimated payout) and a tap on a **poll**'s choice asks before voting: the first vote is free, more cost points where the
  streamer allows them. The banner shows your own points and votes and, once decided, what you won. **Community goals** have
  a tab in the rewards sheet while the channel runs some: progress, and giving points. When Twitch has a **resub** of yours
  to announce, a banner offers to share it, with a message and (your choice) your streak. Points only ever go after you
  entered or saw the amount and pressed its button. The website's own requests; where Twitch wants its integrity check or
  its terms for predictions accepted, the dialog opens Twitch's page. A try after a lost answer reuses its ID, so Twitch
  doesn't charge it twice.
- **Raids, viewers, stream up/down** (`ui/live/ChannelLiveViewModel.kt`, `StreamLiveUi.kt`, `live/LiveStreamEvents.kt`;
  Hermes `raid.<id>` and `video-playback-by-id.<id>`, both anonymous): a banner "Raiding X in 0:42 · N viewers going
  along", then "Raided X" with Go now (only raids *out of* the channel; incoming raids stay chat cards); Settings ›
  Live events › **Follow raids automatically** (on) opens the target when the raid goes, through the normal
  channel navigation (mini player or stop, as for any channel; not on your own channel, not more than a minute late;
  not over a twitch.tv purchase or login page, until it's closed). A lurking or audio-only stream goes on that way in
  the raided channel, also with the app out of sight (`playback/AwayRaids.kt`). Background lurks go along too: in the same
  lane, for the time of a turn (your own Lurk: until the stream ends); a stream whose watch streak is still to keep is
  watched first, and a drops lurk stays for its campaign. In the multi-view the raided channel takes the raider's tile. With the twitch.tv login, going along
  (Go now before the raid went, or Follow raids while the countdown runs) also tells Twitch, so it counts you among the
  raiders (`live/RaidJoiner.kt`); dismissing the banner takes that back. The stream manager shows a raid
  out of your own channel however it was started. The viewer count (`viewcount`, ~every 30 s) updates the stream info
  and the LIVE pill.
  `stream-down`: the player plays out its buffer (until it stalls, at most 30 s), then stops instead of retrying,
  and a banner offers the channel page or to stay in chat; `stream-up` on an open channel that isn't playing offers
  Play. `commercial` (the broadcaster's ad break, with its length) goes to the ad blocker (see playback). The
  raid banner shows wherever a stream plays: over the video in landscape without chat, as a row on the mini player
  and the lurk pill (Go now, ×), as a line in picture-in-picture (tap it to open the app and answer), and per raiding
  channel in the multi-view (`ui/live/RaidWatch.kt`). The other banners need the channel screen; the stream's end also
  works in the mini player.
- **Clip previews** (Settings › Chat, on; `chat/ClipCards.kt`, `ui/live/ClipPreviews.kt`, core `gql/ClipCards.kt`):
  links to `clips.twitch.tv/<slug>` or `twitch.tv/<channel>/clip/<slug>` get a card under the message (thumbnail,
  title, length, channel, who clipped it, views; tap opens it in the browser). Details from Helix `GET /clips?id=`
  with a login, otherwise (and if Helix fails) from the website's GraphQL `clip(slug:)`; cached app-wide (300). Off:
  nothing is looked up. Hermes' `chat_rich_embed` (on `stream-chat-room-v1`) also describes clip links but has no
  length, arrives only for live messages and only for one channel per topic, so links are recognised instead.
- **Gifted subs** on the user card: the gifter's running total in this channel from gift notices in chat
  (`cumulative_total`, shown when the gifter shares it); `channel-sub-gifts-v1` only carries each purchase.
- **Dismissed banners** (Shared Chat, polls, predictions, hype trains, pins) stay dismissed for two days, also after
  a restart (`ui/chat/DismissedBanners.kt`); logging out forgets them.
- **Multi-view chat:** long-press › Reply answers in the message's own channel, with the reply shown over the input.
  Tap a name for the viewer card (account age, follow age in that channel, last live, mention / reply / whisper /
  copy / open channel / block / report, their messages there). Each channel's polls, predictions, hype trains and
  pinned message show over the chat, under the channel's name when several are shown (`ui/multi/MultiUserCard.kt`).
  The chat box has the emote picker and emote suggestions of the channel it sends to (its 7TV/BTTV/FFZ emotes and
  your Twitch emotes there).
- **Redeeming rewards** (twitch.tv login; `ui/chat/RewardsSheet.kt`): tap the points balance under the chat for the
  channel's rewards, cheapest first, with what each asks, and whether it can be redeemed now (paused, sold out for
  this stream, resting with a countdown, points missing). Redeeming uses the website's `RedeemCustomReward` mutation
  (`ViewerGql.redeem`; rewards that ask for a text take it in a dialog and then show up in chat as your message);
  Twitch's refusals are shown in words (not enough points, stream offline, limit reached, …). If Twitch wants its
  integrity check for it, **Redeem on Twitch's page** opens the signed-in popout chat (as for claiming).
  The star on a reward makes it a favorite in that channel, and **Favorites only** lists just those; both are kept
  per channel on the phone (`channels/FavoriteRewards.kt`) and are part of a settings backup.
- **Shouts** (Twitch's beta, twitch.tv login; `shouts/Shouts.kt`, `ui/shouts/`): messages streamers send to groups of
  their viewers after a stream. Home menu › Shouts lists the ones you got (reactions, channel points to claim, delete)
  and, for streamers in the beta, the sent ones and a page to write one (viewer group, text, clip); the stream manager
  has a card for it too. All of it is hidden unless Twitch says the account has received or can send Shouts
  (`GqlShouts.access`). A new one brings a notification while the app is in use. Settings › Chat › "Shouts" turns it all
  off, requests included; the switch shows for the same accounts only, and whenever it is off (`ShoutsSection.kt`).
- **Bits & subs** (twitch.tv login; `ui/chat/BitsSheet.kt`): the diamond next to the points balance opens the
  viewer's Bits and a cheer box (amount, optional message, a confirmation before anything is spent). Cheering uses
  the web chat box's `sendCheer` mutation (`ViewerGql.sendCheer`, AutoMod check on); Twitch's integrity check, when
  it asks, sends the user to Twitch's chat to cheer there. **Get Bits**, **Subscribe** and **Gift subs** open
  Twitch's own checkout (popout chat's Bits button, `twitch.tv/subs/<channel>`) signed in for that page only
  (`WebSessionPurpose.BuyBits/Subscribe/GiftSubs`); payment providers' pages stay in that view, with a line that names
  the site, other links go to the browser (`ChannelPageLinks.target`), and user scripts don't run there. No API sells
  Bits or subs, so the app never sees payment details. In the power-ups tab, **Gigantify an emote** is used in the app
  (`sendGigantifiedChatEmote`, one of your still Twitch emotes) when Twitch says its price; message effects and
  celebrations stay on Twitch's page. Mutation shapes come from open-source clients and weren't checked live.
- **Floating rewards and Bits buttons** (`ui/chat/FloatingChatButtons.kt`): **Rewards** and **Bits & subs** also
  float over the chat (named for the first 8 seconds, then icons), below the lines while chat is short, else at the
  top, so the newest lines are never covered; hidden while typing. The bar's balance and diamond stay either way.
  Long-press one (or Settings › Chat › Floating rewards and Bits buttons) to keep them in the bar only; a dialog
  then says where they went and what they do, with Undo.
- **Channel points** (balance, optional auto-claim, reward names): Twitch's website API with the twitch.tv login
  (`ChannelPointsContext`, `ClaimCommunityPoints`). With the authenticated Hermes socket the balance and the
  bonus come live (`community-points-user-v1`: `points-earned`, `claim-available`; `live/PointsLive.kt`): **Bonus
  ready** shows exactly while one waits, the auto-claim (if on) tries at once, and tapping the chip opens Claim on
  Twitch's page. Without that topic (no twitch.tv login, live events off, socket down) the points are read every 5
  minutes while that channel plays, as before; once the topic is back they are read once to catch up. If Twitch asks
  for an integrity check (only its own apps pass), the app stops claiming and says so, with **Claim on Twitch's
  page**: the channel's popout chat on twitch.tv, signed in for that page only (as for following), where you claim
  the bonus with Twitch's own button.
- **Drops** (`drops/Drops.kt`, `gql/DropsGql.kt`, `live/DropEvents.kt`; home menu › **Drops**, needs the twitch.tv
  login): Twitch's inventory as its website reads it (`Inventory`, `ViewerDropsDashboard`), with a progress bar per
  drop, campaigns not started yet (**Streams** opens the game's category), rewards received and a list of what
  happened lately (claimed, ready, claim on Twitch's page). While a stream plays the viewer's drops topic on Hermes
  (`user-drop-events.<id>`: `drop-progress`, `drop-claim`) moves the bars live, and an earned drop is claimed at once
  (`DropsPage_ClaimDropRewards`; *Claim automatically*, on) or waits for **Claim**. Each claimed or ready drop adds a
  card to that stream's chat and a notification (both switchable in the window; quiet hours apply); the inventory is
  read again every 15 minutes while playing. The drop the stream earns now
  (`DropCurrentSessionContext`, every 5 minutes, plus the live events) pops up as a bar at the bottom edge of the
  player, under its controls (`ui/drops/DropPopupBar.kt`), for 3 seconds (*Pop-up time*) when it moved on by at least
  5 minutes and when a drop is claimed or ready; swipe it left or right to send it away, tap it for the Drops window.
  It only stays there with *Keep the progress bar on screen* (off).
  Progress comes from the minute-watched reports (*Report minutes watched*, on by default) or Twitch presence.
  *Farm drops with auto-lurk* (off by default; needs auto-lurk on): after the streak and auto-lurk list picks, one
  background lurk lane plays a live channel in the game of a campaign you've started (ending soonest first, streams
  tagged DropsEnabled first). After 5 minutes Twitch is asked what that channel earns; one that doesn't earn the
  campaign is swapped for another and skipped for 2 hours. A streak to keep takes the lane over; a drops lurk takes
  over from a lurk by turns. If Twitch asks for an integrity check, the claim is left to its inventory page.
- **Watch streak list** (`streaks/`): for channels you pick with the flame above a channel's chat, a check every ~15 minutes
  (WorkManager) notifies once per stream when it's live and you haven't watched 10 minutes of it here. The Lurk
  button (Settings › Watch streak) opens it in lurk mode. How Twitch counts a streak, and whether it counts this
  app's player, isn't documented.
- **Watch streaks window** (home menu, a channel's streak sheet, Settings › Watch streak; `ui/streaks/`): *Now* lists every streak
  the app knows of, those to watch or save first, with the longest one there and how close the streak is to it. *History*
  tells by day when a streak grew (with Twitch's bonus), was missed, saved or ended (`streaks/StreakHistory.kt`); a tap on a
  channel shows its own. Twitch has no list of streaks and tells nothing about earlier streams, so both start with what the
  app saw. The last 100 events per channel stay on the phone, in backups too, and go at logout or with *Clear history*.
- **Watch streaks on Following** (Settings › Watch streak, on; `streaks/StreakStatus.kt`): live cards show
  "kept" (green: Twitch's bonus came or its streak count rose during this stream), "not confirmed" (amber: watched
  here, Twitch silent) or "at risk" (red). With the twitch.tv login the count is read from Twitch (up to 24
  channels, each at most every 10 minutes), which also finds streaks the app didn't know. A stream the app saw live
  and you missed is listed on top with **Save**: Twitch keeps a streak of 3 or more if you watch 5 minutes of the
  missed stream's past broadcast within 24 hours; Save opens it (Helix `GET /videos`, matched by `stream_id`) and
  the player notes 6 minutes of play. Opt-in **Save missed streaks by themselves** plays it muted in the background
  instead (`streaks/StreakSaver.kt`, same battery exemption as auto-lurk; always while auto-lurk is on; without a
  past broadcast, one clip of that stream played to its end: Helix clips made between the stream's start and the
  app first seeing the channel offline, without a `video_id`, so never another stream's; Save does the same in the
  clip player), else the check notifies once: right away when Android doesn't let the save start (no exemption from battery
  optimisation; it is still tried at every check), otherwise shortly before the 24 hours are over. Each check asks Twitch's
  website for the last stream of all offline channels in one request, so a stream between two checks is found also when the
  channel keeps no past broadcasts. When the channel goes live again first, the missed stream stays savable for its 24 hours:
  its save then goes ahead of the lurks. While a save plays (by itself, or in the video player after Save), Twitch gets the
  web player's reports for it (`streaks/ReplayReporter.kt`; *Report minutes watched*, needs the twitch.tv login).
- **Auto-lurk** (Settings › Watch streak, on; it only ever plays channels you picked; `streaks/BackgroundLurk.kt`, order in `streaks/LurkPlan.kt`): the
  **auto-lurk list** is picked with the headphones above a channel's chat, or by holding a channel on
  Following (live or offline; the ⋮ menu and Browse's cards have it too). Order: streams not yet watched for the
  streak (watch streak list first, then the auto-lurk list; longest running first), each for 11 minutes; then the
  auto-lurk list by turns, the stream furthest behind its share first, for the chosen time each; a channel only on the watch
  streak list isn't lurked once its streak is watched. A channel's share is its **lurk priority** (0 to 100%, 50% unless
  changed; a slider under the list, or *Lurk priority* in a listed channel's menu): time lurked in the stream divided by the percentage
  is kept even, so 100% gets up to twice the time of 50% (a channel can't fill more than one of the two places). It only matters
  while more channels are live than can be lurked. At 0% there are no turns, only the lurk for the streak; the streak order ignores
  the percentage, and so does creator support's priority switch. A lurk for a streak cuts a turn short; when one ends by
  itself the check runs again at once. Stop in its notification leaves that stream alone; a stream of the watch streak list
  whose streak is still to keep only rests for an hour. Taking a channel off its list ends a lurk playing there. Android 12+ only lets an app
  start playback (a media foreground service) from the background with a documented exemption; the one that fits is
  the user excluding the app from battery optimisation. The first pick (or starting auto-lurk by hand) asks for
  notifications if they aren't allowed (they show the lurk, with Stop; it runs without them too), explains the cost (a whole stream in the lowest
  quality, ~100-250 MB an hour) and then asks Android for that exemption (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`,
  `ui/settings/LurkSetup.kt`). A lost connection is waited out; other playback errors are retried for about two
  minutes with a fresh stream link before the lurk gives up (`streaks/LurkRetry.kt`). A stream
  whose streak is still to keep is then tried again after 5 minutes, then 10, then every 30; any other after half an hour
  (`streaks/FailedStreams.kt`). With it, the streak check may start lurk mode by itself (muted, lowest
  quality, a notification with Stop and Watch) for one channel at a time, turns lasting 15/20/30/60 minutes, and
  marks the stream watched after 10 minutes played, as the player and the multi-view do. Quiet hours set to "No notifications" hold back only the reminders,
  "No checks" the lurks too.
  Never on low battery or battery saver, on mobile data while background downloads are Wi-Fi only, or while the
  app is in use or something plays; then the usual reminder comes. Opening the app takes the lurk over (it isn't
  stopped at the end then). **Google Play** only allows that permission for a few kinds of apps, so a Play build
  would have to drop it and send people to Android's battery settings list instead; the GitHub build keeps it.
- **Creator support** (Settings › Creator support, off; `streaks/CreatorSupport.kt`): the creator's channel
  (`CREATOR_ID`, its Twitch user ID, so a rename is tracked) joins the background lurk like an auto-lurk
  list channel, even with auto-lurk off (then it's the only channel lurked); its missed streams aren't saved. With
  priority it goes first among the turns and may cut another turn short, never a streak still to keep. Asked once,
  about 7 days after the app's first open (`CreatorSupportPrompt` in `MainActivity`); any answer ends the asking.
  The question offers lurking and, with an account that doesn't follow the channel yet, following it (both ticked);
  the settings page has a Follow button too. A refused follow gets the usual follow dialogs (web login, integrity).
- **Reconnecting** (`chat/ChatSource.kt`): EventSub's keepalive and `session_reconnect`, IRC PING/PONG with an idle
  check, backoff, an immediate reconnect when Android reports the network back (or a switch between Wi-Fi and
  mobile), then the gap is filled from recent-messages (deduplicated by message ID).
- **Settings › Chat:** message times, deleted messages (greyed / struck through / blurred on Android 12+, masked
  before / hidden; tap to reveal), Shared Chat marks, event cards, stacking redemptions, badge groups, hidden badges
  and badge size, channel point claiming. Watch streak settings have their own page (Settings › Watch streak).

### Emotes

- **What you can use:** all your Twitch emotes (`GET /chat/emotes/user`, every type: subscriptions, Bits rewards,
  follower, Hype Train, rewards, limited-time, Prime/Turbo, globals, …), asked for the channel you're in, which is
  how its follower emotes are included once you follow it. Other channels' follower emotes and other channels'
  7TV/BTTV/FFZ emotes are never offered (`EmoteCatalog`). Twitch emotes in messages are always shown as Twitch sends
  them.
- **Picker:** Favorites (hold an emote, or from its info sheet), Recently used and Most used (counted from the
  messages you send, kept on the phone), this channel (its Twitch emotes, then its 7TV/BTTV/FFZ), other channels'
  Twitch emotes with each channel's name and picture, Twitch extras and global, 7TV/BTTV/FFZ global. A row on top
  jumps to a group; search covers all.
- **Emote info:** tap an emote in chat: large image, service, kind (e.g. sub emote tier 2, follower, global),
  the owning channel (Twitch) or its creator (7TV/BTTV/FFZ), whether you can use it in this chat, and actions
  (favorite, copy name, open its page). Long-press on the message still opens the message menu. Helix can't look
  up an emote by ID, so for a Twitch emote that isn't one of yours, the channel's or a global one (and for
  everything when not logged in) the app asks what twitch.tv's own emote card asks: `emote(id:)` on Twitch's
  website API, anonymously (owner, type, tier; `twitch/gql/EmoteCardGql.kt`, cached for the app's run).
- **Shared chat:** a message's 7TV/BTTV/FFZ emotes are those of the channel it was sent in (`RoomEmotes`), so a
  word never turns into another channel's emote.
- **7TV live:** while a chat is open, 7TV's EventAPI (`wss://events.7tv.io/v3`, one connection;
  `emotes/LiveEmotes.kt`) adds, removes and renames the channel's 7TV emotes the moment they change there (also a
  switch to another active set), for new messages and the picker. **Personal emotes:** 7TV subscribers' own emote
  sets, which 7TV announces for the people chatting in a channel, are matched in that person's messages only.
  Follows the 7TV switch in Settings. **BTTV personal emotes** (BTTV Pro) come the same way from BTTV's documented
  WebSocket (`wss://sockets.betterttv.net/ws`: `join_channel`, then `lookup_user` with the chatter's `emotes`;
  `emotes/BttvPersonalEmotes.kt`), following the BTTV switch.
- **7TV paints and badges:** the same 7TV connection (`cosmetic.*` + `entitlement.*` in each open room's channel
  context, multi-view rooms too) says which chatters have a 7TV badge or name paint (`emotes/ChatCosmetics.kt`,
  bounded: the last 3,000 users, forgotten when no chat is open). The badge comes after the Twitch badges (its own
  "7TV" group in Settings › Chat › Badges; tapping it shows its tooltip); the paint is drawn over the name as 7TV's
  extension draws it with CSS (`ui/channel/NamePaints.kt`): linear gradients at their angle, radial ones out to the
  farthest corner (circle or ellipse), `repeating-` ones tiled, image paints stretched over the name (their first
  frame: animated ones stand still), and the first drop shadow (one is all a text span can take, like 7TV's
  "reduced" shadow setting). Also in the user card's header. 7TV only announces people whose 7TV extension is
  active in that chat, so names fill in as they chat. Settings › Chat: "7TV name paints" (on; needs 7TV on).
- **Loading:** a channel's emote lists are kept on the phone and show at once when it opens again; the images its
  chat used most last time download first, then its own emotes, then global ones.
- **Pre-loading (Settings, on):** in the background, every ~6 hours, the Twitch and 7TV/BTTV/FFZ emotes of followed
  and saved channels that were live in the last 7 days are downloaded, a few channels per run (each at most once a
  day, at most 300 images per channel and 1,200 per run). BTTV and FFZ lists are re-checked with conditional
  requests (304 when unchanged); 7TV offers none, so its list is downloaded and compared. Images already on the
  phone are never downloaded again. It never runs while the app is open or a stream plays.
- **Background downloads on Wi-Fi only** (Settings, on): all such background downloads wait for an unmetered
  network (`background/BackgroundDownloads.kt`, for any later background work too).
- **GIFs:** animated emotes play everywhere (animated WebP from Android 9, GIF versions before). GIFs sent with Twitch's
  own picker (EventSub `gif` fragments, the IRC `gifs` tag) are pictures on a line of their own, loaded from the address
  Twitch gives, GIPHY's; Settings › Chat › **Show GIFs in chat** (on) off: only their title. **Preview GIF
  links** (Settings, off): a small preview under messages linking a `.gif`, a Giphy or a Tenor page (Tenor's animated
  GIF from the `og:image` in the page's head, at most 64 KB of it read; Tenor's oEmbed still if that fails); tap to
  open. Nothing is loaded while it's off.

### About playback and ads

Twitch has no official API for playing streams in your own player. Ultraviolet asks Twitch's web-player endpoint
for the stream, as Streamlink and other third-party players do (`core/twitch/.../playback/PlaybackResolver.kt`).
Twitch can change or block that at any time. The player is anonymous to Twitch unless you add your twitch.tv
login (below); only then do Turbo and subscriber ad-free viewing apply.

**Ad blocking** is off by default. Turned on (Settings › Playback › Block ads), every HLS media playlist passes through
`AdFilter` (`core/twitch/.../playback/AdFilter.kt`) before the player reads it. The filter removes the segments
Twitch marks as ads (an `#EXTINF` title other than `live`, or a `twitch-stitched-ad` date range), the way
Streamlink's `--twitch-disable-ads` does. Blocking ads is against Twitch's terms of service.

With **Keep playing during ads** (on by default), the app then asks Twitch for the same stream as other players
(the popout player, a PlayStation's, its Android and iPhone apps and others; see `PlaybackResolver.backupPlayers`) until one comes
without the ad break. From where the ads would start the playlist goes on with that copy's segments, and with the
stream's own again once it has the next moment (`AdSplicer`): nothing repeats or is missing, and the distance to live
stays. The player shows "Ad break skipped" with its controls. A copy in another quality plays outright until the
break is over. Switching the whole stream to it and back is seamless: a second
player loads the other copy in the background and takes over the picture, sound and media session once it has
reached the same moment of the stream (`StreamSwitcher` / `GaplessSwitch` in core, `SwappablePlayer` and
`SeamlessSwitchOps` in the app); if it can't (an error, 12 s without getting ready, a low-RAM phone) the player
reloads in place as before, holding its last frame. Should the backup copy get ads too, another player's copy is
taken. When no copy is ad-free, the stream goes on from its own recording, the one that is on the channel's page
afterwards, which has no ads and ends some seconds behind live (`RecordingStreams`), and is back at live after the
break. Without one (or only for subscribers) the stream waits, and once the picture stands still a line at its bottom
edge counts down. When the broadcaster starts a break while the channel screen is open, Hermes says so (`commercial`, with its length) before the ads reach the playlist: the backup copy is fetched right then (`AdBlocker.breakAnnounced`), and the countdown uses that length when the playlist gives no end. The stream is asked for as the embedded player, which Twitch starts with ads less often, and loaded again in the session it has, which has no new ads. Blocked ads aren't downloaded, and nothing reports them as watched; watched minutes are reported as ever, through ad breaks too. No third-party proxy
servers are used. The techniques come from TwitchAdSolutions' `vaft` script; see
[docs/ad-blocking.md](docs/ad-blocking.md) for details, what was adopted and what wasn't.

**Past broadcasts** (with Block ads on, except for channels in Support mode): Twitch builds ads into the playlists some
viewers get for a replay (since December 2026). The app then plays the video's own files, which other viewers get to
begin with (`VideoPlaybackResolver.withoutAds`). Videos saved for offline are saved as Twitch sends them.

**Muted parts of past videos** (Settings › Playback › Past videos › Restore muted sound, on): Twitch mutes parts of a
video for the music in them. While its servers still have the original (usually for half a day to a day after the
stream, on some channels for weeks) the part plays with its sound: its own original, or the sound of another quality put
under the picture (`RestoredSound`, `MutedSoundDataSource`; `MutedPart`, `PartSound` in core). A video saved on the phone in
that time keeps the sound. Where nothing is left, "Twitch muted this part" says why it is silent. How it works and what was
measured: [docs/muted-videos.md](muted-videos.md).

**Ad-free with your Twitch account** (comes with logging in inside the app; otherwise Settings › twitch.tv login):
log in to twitch.tv inside the app (or, under *Advanced*, paste the `auth-token` cookie from a computer). Streams are then requested as you, the way Twitch's own player does, so Turbo and
channel subscriptions leave the ads out, whether or not *Block ads* is on. That token has full access to the account: it is stored encrypted and
only sent to Twitch (`gql.twitch.tv`, and `id.twitch.tv` to check it). If Twitch refuses it for playback (it may
ask for an integrity check only its website can pass), the app plays anonymously and says so in chat.
Whether a stream is ad-free for you is read from the playback token Twitch hands out (its `subscriber`, `turbo`,
`hide_ads` / `show_ads` fields, `AccessTokenInfo`): then the stream is played directly, the proxy is skipped, no
backup stream is prepared for ad breaks, and the player shows "Ad-free: subscribed" (or Turbo). At the same time
the app asks Twitch's website API what twitch.tv asks for its Subscribe button and Turbo badge
(`user.self.subscriptionBenefit`, `currentUser.hasTurbo`; `twitch/gql/ViewerBenefits.kt`, cached per channel for
30 minutes): it only decides when the token says nothing about subscription or Turbo, never against an explicit
token, and never holds the stream up more than 2.5 s. When the app's own login (the same account) has the
`user:read:subscriptions` permission, Twitch's official API answers the subscription part first (Helix
`GET /subscriptions/user`: 200 = subscribed with its tier, 404 = not; `playback/SubscriptionLookups.kt`), and the
website's answer is the fallback and still the only source for Turbo (Helix has no Turbo read). Logins from before
this permission see the "log in again" banner on the start screen, which says what it's for. The player's note
then shows the tier ("Ad-free: subscribed · Tier 2"). The ad filter still looks at the playlists, so if Twitch
sends ads after all they are handled as usual (`playback/StreamSource.kt`).

**Third-party proxy** (Settings, off by default, behind a warning): an `https://` URL with `$channel`, e.g. in the
format Xtra uses. The master playlist is fetched from it instead of from Twitch, so a proxy in a country without
ads gives an ad-free stream; the video itself still comes from Twitch's servers. The proxy only gets the channel
name, never the login, and if it fails the stream plays directly from Twitch. The risks shown before turning it
on: the operator sees what you watch and your IP address; a dishonest proxy could hand you other video, ads or
tracking links; proxies go down and can make high qualities buffer; and it's against Twitch's terms. No proxy is
built in. If both are set, Twitch is asked first with your login: when that stream is ad-free (subscription,
Turbo) the proxy isn't used; otherwise the proxy comes first.

**Support mode** (the heart on the player, managed in Settings) turns blocking off for chosen channels, so their
ads play normally. Whether Twitch credits ads watched in a third-party player to the streamer isn't documented:
the app plays the ads Twitch serves, but it doesn't send the ad-tracking calls Twitch's own player may make. Subs
and Bits are the reliable way to support a streamer.

### Latency

Twitch's media playlists end with `#EXT-X-TWITCH-PREFETCH` lines: the segments being made right now. With **Low
latency** on, they are handed to the player as ordinary segments (`LowLatencyPlaylist`, as Streamlink's
`--twitch-low-latency` does), except around ads and discontinuities. Latency is "now minus the segment's
`PROGRAM-DATE-TIME`"; since a phone clock can be seconds off, the app measures it against Twitch's servers
(`ServerClock`: the master playlist's `SERVER-TIME` and the `Date` of uncached Twitch responses) and takes the
difference out. Twitch's media playlists also declare `#EXT-X-TARGETDURATION:6` for 2 s segments, and HLS players reload a live
playlist only once per target duration: the player would hear of new segments up to 6 s late and sit 9-11 s
behind. The app sets it to the real segment length (`LowLatencyPlaylist.tightenTargetDuration`), so playlists are
reloaded every 2 s (with Low latency off too).

**Low latency** is Twitch's low-latency mode: the stream is requested with `fast_bread=true` (as Twitch's player
does), which is what makes the prefetch segments appear, and the player is tuned for them. Measured at source
quality, a prefetch segment's video arrives about 0.3-0.5 s after it happens. Without Low latency the target is 6 s.

**The latency target adapts** (`LatencyGovernor`, Settings › Playback › Adapt to connection, on by default). Below
about a second the buffer is too thin for a phone's connection, so:
- **Floor** (never below): what the stream allows, from its timing rather than a fixed number: half a segment with
  Twitch's prefetch (1 s for its 2 s segments), 1.75 segments without (3.5 s: a channel with low latency off; the
  info boxes say why), three parts or the server's hold-back for standard low-latency HLS. During an ad break whose
  copy lacks the segments still being made, the floor is that of complete segments; a stream through a proxy and a multi-view tile
  get 0.5 s more. Settings › Playback › Lowest latency (Auto / 1 / 2 / 3 s) can raise it.
- **Start** half a second above the floor (1.5 s), and come down 0.25 s at a time after 2 minutes without trouble.
- **Raise** after a stall (+0.5 s; +1 s for a second stall within a minute), when a segment loaded at the live edge
  arrives later than the target leaves room for (to that delay + 0.4 s), when the measured connection is slower
  than the quality's bitrate, or when the buffer runs almost dry twice in a minute; at most 5 s (Normal: 6 s,
  +1 s steps, up to 10 s). A lowered target that fails within 2 minutes makes the next step down wait twice as
  long (up to 16 minutes).
- The raised target becomes **real buffer**: after a stall the player waits until it has what the target leaves
  buffered (the target minus the measured delivery delay) before it plays on, instead of half a second; closer to
  live than the target it plays slightly slower (down to 0.95×) until it's there; and it doesn't speed up again for
  10 s after a stall.
- Catching up, skips and jumps to live, the seamless switch and a refresh never land closer to live than the
  target. The Behind box shows "target 2.5 s ↑" and a line below says why ("raised after a stall, 40 s ago"); the
  debug log (tag `playback`) records every change. Off, the target stays at the floor (1 s with prefetch).

`CatchUp` is stepless: from more than 0.2 s behind the target (1.5 s without Low latency) until within 0.06 s, it
plays faster in proportion to the distance, reaching the maximum catch-up speed 1.5 s behind (6 s); never faster on
a buffer under 0.35 s (or half the target's headroom, when that is more); slower in proportion as the buffer
empties, or keeps falling over a segment's time (down to 0.95×); and it drops to 1× the moment it reaches the
target. The speed glides in 0.01
steps, at most every half second, so the audio time-stretcher isn't re-tuned constantly. Media3 applies this speed
internally and keeps reporting 1.0, so the Speed box reads it from the speed control. A
stream starts at the beginning of a segment, up to 2 s too far back, so once it is ready the player skips the
difference inside what it already buffered (instant, nothing reloaded). More than a minute behind, it jumps to live.
Media3's own speed control is replaced (`LiveSpeedControl`).

**After an ad break, a reconnect or a long stall** playback is often far behind its target. Catching up 10 s at
1.15× takes over a minute, so `LiveRecovery` decides: within what the maximum catch-up speed makes up in about
15 s (Low) / 30 s (Normal), the speed does it; further behind, the player skips ahead inside what it has already
loaded (instant, no reload), or jumps to the target behind the live edge when that isn't enough (one short
rebuffer).

**Buffer** (`BufferPolicy`, `GovernedLoadControl`): for a live stream the buffer can't hold more than the distance
to live, so with Low latency it is about a second whatever is configured; there, buffer and latency are the same
choice, which is why the governor raises the target rather than a buffer size. When there is more to load (Normal
latency, after a pause or a break) the player keeps loading steadily up to 30 s instead of filling up and then
waiting until it's almost empty. It starts with half the target buffered (at most 1 s) and, after a stall, waits
for what the target leaves buffered (at most 2.5 s). Nothing behind the playhead is kept, and memory is capped at
48 MB.

**Starting a stream fast** (`StreamPrefetch`): pressing a stream card already starts looking up its stream (access
token and master playlist), before the tap is complete; every channel opening goes through the same lookup and the
channel screen takes that answer (used once, within 30 s). The stream is looked up alongside the channel, not after
it (ad blocking's per-channel exception is matched by name until the channel's ID is known). The master playlist
just downloaded is handed to the player (`PrimedPlaylists`), so it isn't downloaded twice, and the connections to
the playlist and segment servers are opened meanwhile (one small playlist, a HEAD request), so the first playlist
and segment skip DNS/TCP/TLS. The first quality comes from what this kind of network managed earlier in this run
(`BandwidthMemory`, Wi-Fi / mobile data, 30 minutes) rather than Media3's guess; a switch between Wi-Fi and mobile
data mid-stream moves the estimate to the new network's (unknown mobile data: at most 2.5 Mbit/s until segments
measure more), so a handover doesn't stall on the old network's quality.

**Changing quality:** lurk mode on or off, a quality picked by hand, a limit for the network and the sizes of multi-view tiles
change what the running player loads next (`SteadyTrackSelector`), without a reload: the sound never stops. What is buffered
still plays in the old quality, so the picture follows a few seconds later.

**Seamless reloads:** a refresh (fresh stream link) and switching audio only on or off use the same
second-player hand-over as the ad-break switch (see docs/ad-blocking.md): the new player loads in the background
and takes over in step, so nothing rebuffers or flashes black. If that can't be done (low-RAM phone, the player
in an error) or doesn't work out within 12 s, the stream is reloaded as before. Turning Low latency on or off still
reloads plainly.

**Connection problems** (`PlaybackResilience`): downloads that fail for lack of a network are retried with a
growing pause (1-5 s) for as long as it takes, while the player plays what it has; the player shows "No
connection" or "Reconnecting…". Twitch's stream link carries a token that expires: a 403 / 410, or a link past
the token's `expires`, gets a fresh link by the same rules as at the start (login, proxy). Other errors are
retried a few times, then the player offers "Try again". Out of sight, a stream without a network for 10 minutes is
stopped to save battery.

**Data saver** (Settings): on metered networks it caps the video, stops streams and past videos (with "Play anyway"), or cuts
every connection. With anything set there, or the day's mobile data used up, video downloads wait for Wi-Fi. A fully saved
video always plays. Downloads that lost their network go on by themselves when it is back, also with the app closed
(`downloads/DownloadResumeWorker.kt`).

**Saving clips** (the button in the clip player, and in the window after making a clip; `downloads/ClipSaves.kt`, `ClipFiles.kt`): the best
quality goes to Movies/Ultraviolet as an MP4 named after the channel and title. These are ordinary files: they show in the gallery and stay
when the app is uninstalled. It goes on with the app closed, and waits for Wi-Fi under the same data saver rule as video downloads.

Low-latency segments download only as fast as they're broadcast, which Media3's bandwidth meter takes for a slow
connection (Auto quality would step down to the lowest). The app's meter (`LiveBandwidth`) counts a segment that
took about real time as "at least this fast" and only lowers the estimate for downloads slower than real time.

**Audio only** and **lurk mode** restrict the master playlist (`VariantFilter`) to the audio rendition or the
lowest video quality: turning video off in the player alone would keep it downloading the first (best) quality.
Whether Twitch counts a viewer from a third-party player at all isn't documented; lurk mode loads the stream like
any other viewer would, just in the smallest video quality.

### Twitch presence (opt-in)

Settings › **Twitch presence while watching** (off by default). While a stream plays in the app's own player (ad
blocking, low latency, gestures and PiP unchanged), Twitch's own channel page runs alongside it, hidden,
signed in with your twitch.tv web login, muted and at its lowest quality, so Twitch's own website sees you watching.
It's a page like a browser tab: the app only changes how it looks and sounds (the video element muted, the player's
own stored quality preference at 160p, CSS that shows just the video while it's hidden). It never clicks,
reads or sends anything on the page's behalf; whatever Twitch counts is reported by Twitch's own code. **Whether
Twitch counts it for watch streaks and channel points isn't documented** – check on your account.

- **Where it shows:** nowhere: the page sits in a small tile behind the app's own screens, never seen but still
  drawn (Android pauses web views that are gone or invisible). A channel's ⋮ menu › "Show Twitch presence" opens
  a panel with the whole page (tap Follow or the points bonus there yourself), the running time, estimated data
  and Stop. In the background (no PiP) Android may pause it, and the app doesn't fight that.
- **When:** for all channels or only picked ones (a channel's ⋮ menu › "Twitch presence here"); whenever a stream
  plays or only while lurking (incl. the watch-streak reminder's Lurk); Wi-Fi only or also mobile data; stop after
  15/30/60/120 minutes or never. It stops when playback stops (after 30 s paused), the channel changes, you log out,
  the timer ends or the network rule says so. One at a time; not in multi-view or the background auto-lurk (no
  screen to show it on).
- **Data and battery:** about 0.2–0.5 Mbit/s (≈ 90–225 MB per hour) on top of the app's stream, plus the page's
  CPU. Desktop site by default (where Twitch shows points and streaks); the mobile site is a setting.
- **Your login:** the `auth-token` cookie from the app's encrypted web login goes into the page's cookie store only
  while it runs and is wiped (cookies and site storage) when it stops; a crash marker makes the next start wipe it
  too. Where the phone's WebView supports profiles (androidx.webkit), the page has a profile of its own, apart from
  the login and channel-page web views; otherwise it shares Android's one cookie store and steps aside while another
  twitch.tv page in the app is open. If the page doesn't load or no video arrives, a note over the app says so, with Retry.

### Without a login

"Continue without login" on the login screen works without a Twitch Client ID too. Channel data comes from
Twitch's GraphQL endpoint with the web site's public client ID (`core/twitch/.../publicapi/TwitchPublic.kt`), the
same unofficial route as playback; chat is read over Twitch's IRC WebSocket as an anonymous `justinfan` user
(`chat/AnonymousChat.kt`). Both can break when Twitch changes them. Saved channels are stored on the phone only.

### Backup, restore and damaged files

Settings › Backup & restore saves the settings, lists, moderation notes, watch stats and places in videos to one file and
puts them back from it. Logins, user scripts and downloaded videos aren't in it. A saved file is read back at once to see that it is whole.
Restoring checks every part first, leaves damaged ones out, and keeps a copy of what it replaces. If the app
crashes twice before it has been on screen for a few seconds, the restore is undone by itself. Settings that send
streams through someone else's server have to be agreed to again.

The app also keeps **copies on the phone** (`files/copies`): one a day while it is used (the last three, and one for each
of four weeks), and one before a logout or a restore (the last three). Tap one in the same place to go back to it. They hold no
logins, and go when the app is uninstalled: the file is for that.

**Automatic backups** (off until you choose a folder in the same place) save such a file to that folder once a day when
something changed, also with the app closed (`backup/FolderBackups.kt`). Each is read back before older ones go: the last three
stay, and one for each of four weeks. Files of another phone or an earlier install are never deleted. After a
reinstall, choose the folder again and tap a backup in the list. A folder on the phone survives an uninstall but not
a lost phone; a synced folder, or one of a cloud app that Android's folder picker offers, covers both. When backups fail for three
days, a notification says so.

A settings file, watch log, moderation database or download list that got damaged is put back from its last copy
at the next start, and the damaged one is kept in a `damaged` folder next to it.

### Stream manager and OBS remote

For running your own channel from the phone while you stream from a PC (streaming *from* the phone isn't
supported). Menu › **Stream manager**: overview (live state, viewers, next ad, snooze/run ad, marker, clip),
stream info with presets, polls and predictions, channel point redemptions and rewards, raids, and a live
activity feed. Twitch only lets an app fulfil or refund redemptions of rewards created in that same app, so
rewards made on twitch.tv are shown read-only (they can be copied into the app).

**OBS remote** (the OBS tab) needs OBS Studio 28 or newer, which has obs-websocket built in:

1. In OBS: **Tools › WebSocket Server Settings**, tick **Enable WebSocket server**, keep **Enable Authentication**
   on, and note the port (default 4455). **Show Connect Info** shows the PC's IP and the password.
2. In the app: Stream manager › OBS, enter that IP, port and password.
3. The phone must reach the PC: same Wi-Fi, or a VPN such as Tailscale. Don't forward the port to the internet:
   obs-websocket has no encryption (`ws://`), so the app warns when the address doesn't look local. The password
   itself is never sent (challenge-response) and is stored encrypted on the phone.

The OBS tab then has: start/stop streaming (both ask first) and recording, the replay buffer (start, stop, **Save replay**; shown
when it is set up in OBS's output settings), stream health, scenes with **Studio mode** (scene buttons pick the
preview, **Transition** puts it on air), the transition in use and its duration, the sources of the scene being
worked on (show/hide each), and every audio input's mute and volume (-60 to 0 dB, set when the slider is let go).

Because the OBS address is typed in at runtime, the app's network security config allows cleartext connections
in general but pins every Twitch domain to HTTPS-only (`app/src/main/res/xml/network_security_config.xml`).

