# Handoff

The lasting overview of Ultraviolet for the next session: architecture, conventions, testing. What a single branch
did goes into its own note in `docs/handoff/` (see the README there); read those after this file, newest first.

## Status (2026-11-27)
- Android-only Twitch client (Kotlin, Compose): login or guest, native playback with ad blocking and adaptive
  latency, chat with 7TV/BTTV/FFZ, moderation, stream manager + OBS remote, Hermes live events, Twitch presence.
- **Almost nothing has run on a device.** Verified by the user (Pixel 10 Pro, GrapheneOS): device-code login, native
  playback, live chat. Everything else is unit-tested only; each topic below lists what to check on a phone.
- The last branch (integrity refusals in the player, `PlaybackException.IntegrityRequired`) was never built (no
  Android SDK, Maven Central 429): run `./gradlew test :app:assembleDebug :app:lintDebug` first.

## Open items (most important first)
- **Twitch's integrity check** refuses follow/unfollow, channel-point claims and (probably) redeems via GQL. Fallback:
  Twitch's own page in a WebView signed in with the user's `auth-token` cookie. Unverified whether that cookie alone
  logs the page in; next step: allow `/login` inside that page. A Custom Tab (user's browser session) is the
  token-free alternative.
- **twitch.tv web login in a WebView** showed a blank page on the user's phone; several fixes (UA/client hints,
  awaited cookie wipe, blank-page watch with plain-UA reload) are unverified. Paste-token fallback is under Advanced.
- **Samsung device-code login** (S26 Ultra) fix unverified: Twitch's app claims all twitch.tv links; Samsung
  Internet may still hand /activate to it. Next step if so: an in-app WebView for /activate (the in-app login).
- **Multi-view tiles** lack: `PlaybackResilience`, backup copies / `AdBlocker`, arrival measurement, latency
  settings, `ProgramTimeDrift` correction, banners, history, user card, clip cards, presence.
- **Mini player:** no ad-break overlay.
- **Background:** chat, chat history and mod feeds run only while their screen is open; OBS connection and stream
  activity feed are not kept in the background. `BackgroundLurk` doesn't notice Media3 refusing the foreground start
  (`MediaSessionService.Listener` → fall back to the reminder).
- **Moderation gaps:** shield mode settings, blocked terms, banned list, VIP/mod management, a `/pin`
  command; user card doesn't show current ban/timeout (`GET /moderation/banned`, scope already granted);
  unknown commands like `/me` get the command list (Helix send-chat runs no commands); no "clear chat history" setting.
- **Ad blocking:** whether ads reach a viewer's playlist soon after Hermes `commercial` is unknown (the container gets no
  ads). See `docs/ad-blocking.md`.

## Conventions
- Changelog: never edit `CHANGELOG.md` on a branch; write `changelog.d/<branch>.md` (`node scripts/changelog.js new`).
- Session notes: `docs/handoff/<YYYY-MM-DD>-<branch>.md`, not this file.
- Hotspot files (`ChannelScreen`, `ChannelViewModel`, `ChatList`, `ChatText`, `AppNav`, `SettingsScreen`,
  `PlayerBox`, `PlaybackService`, `HelixClient`, manifest, `strings.xml`, DI modules) get only small additive edits.
  Each area keeps its own files: own `strings_<area>.xml`, own DataStore, own Hilt module or `@Inject` classes.
  `HelixClient.get/send/sendRaw` are internal so endpoints are extension functions in the area's file.
- Twitch's unofficial APIs (web GQL, usher, Hermes) stay isolated in one file each and fail gracefully. No
  Client-Integrity capture/replay, no clicking or scripts in Twitch's pages (one exception: the opt-in accessibility
  bonus clicker), no spoofed player telemetry, no third-party proxy shipped.
- `DebugLog` (Settings › Debug, tags `playback`, `chat`, `points`, `streaks`, `auth`, `tags`, `presence`, `clip`, …):
  never names, tokens, URLs, message text or exception messages.

## Decisions (product)
- Android only, never iOS. minSdk 26 (PiP), targetSdk 36, compileSdk 37; AGP 9.5 with built-in Kotlin (no
  `kotlin-android` plugin), Kotlin 2.4, KSP2, Hilt, Media3, Coil 3, Room. Versioning: `version.properties` only.
- Distribution: GitHub Releases + Obtainium only (no Play, no F-Droid). Repo is private → Obtainium needs a token.
  A Play build would have to drop `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and open the settings list instead.
- Go-live notifications by WorkManager polling (default 30 min, 15/30/60/120; quiet hours default 22:00-07:00 but
  off; muted channels). No relay server, no Firebase. No streaming from the phone.
- Scopes are all requested at login (Twitch grants scopes only then); adding one shows everyone a "log in again"
  banner (`missingScopes` compares `/oauth2/validate`'s answer with `Scopes.all`). Added so far: `bits:read`,
  `user:read:subscriptions`. Not requested: `channel:read:hype_train`.
- Guest = a session state (`account == null`), not an app mode; moderation and stream manager hidden.

## Architecture
- `core/twitch` (plain Kotlin/JVM, OkHttp, kotlinx.serialization, unit-tested): `auth/DeviceCodeAuth` (public
  client, no secret, no redirect URI; poll `IOException`s retried until expiry), `helix/` (401 → one refresh, retry),
  `eventsub/EventSubClient` (ONE shared socket, ref-counted subscriptions as cold Flows), `chat/` (EventSub and
  anonymous IRC → `ChatEvent`), `playback/` (resolver, ad filter, catch-up, governor, gapless switch – all pure and
  clock-free), `live/` (Hermes), `emotes/`, `gql/`, `obs/`, `moderation/`, `stream/`, `publicapi/` (anonymous GQL).
- `app`: `session/SessionStore` (tokens AES-GCM with an Android Keystore key in DataStore; `allowBackup=false`
  because the key can't be restored; validates hourly as Twitch requires), `PlaybackService` (MediaSessionService
  owning the players; screens use a `MediaController`), `NowPlaying` (singleton shared by screens and service),
  `ChannelViewModel` + separate `ChannelModViewModel` / `ChannelChatViewModel` collecting the same flows
  (ref-counting means Twitch sees one subscription), `LocalAppActions` for navigation from shared screens.
- Storage (`storage/`): every DataStore is a `guardedDataStore`, never `preferencesDataStore` (a damaged file would crash
  every start); a JSON file of its own is a `SafeFile`; a list in a DataStore is a `StoredList`, or uses `setAside` before
  it writes over text it couldn't read. A new store is in backups by itself: logins and secrets go in
  `SettingsBackup.LOGINS`, caches in `NEVER`. Data outside DataStores needs an entry in `SettingsBackup.EXTRAS`.
  Backups to the user's folder: `backup/FolderCopies` only ever deletes files with this install's tag, and only after a newer
  one was read back; its state is in no backup, as the folder's access isn't either.
  Text a server sends is read with `ResponseBody.text()`, which has a limit, not `string()`.
- Logout (`AccountCleanup`): a copy for Backup & restore first (`backup/CopyKeeper`), then notifications off, web login + WebView cookies/storage, pending login, follows and mod
  caches, watch-streak data, watch stats, used rewards, Network list, schedule reminders, stream info presets, dismissed banners,
  presence; keeps saved channels, mod history/notes and Settings. New stores about the account's viewing or streaming belong in
  `clearAccountData`. "Continue without login" drops the twitch.tv and TV logins but keeps the records (`beforeGuest`);
  "Log in again" refuses another account.
- Several accounts (`session/ParkedAccounts`, `AccountSwitcher`): the ones not in use are parked in `files/accounts/<user ID>` and swapped
  in at start. New stores about an account also belong in `ParkedAccounts.STORES` / `FILES`.

## Playback
- Native playback via the web player's GQL `PlaybackAccessToken` + usher HLS (`PlaybackResolver`, the one file
  Twitch can break). `fast_bread=true` is Twitch's low-latency request (makes `#EXT-X-TWITCH-PREFETCH` appear).
- `StreamSource.resolve` is the one place deciding login / proxy / direct: web login first; ad-free → done; else
  proxy, then direct. An integrity refusal is not asked again (proxy still tried). `LoginRefusal` (401 = Expired /
  Integrity / Other) drives a note; an expired login is never deleted automatically. `StreamPrefetch` starts
  resolving on card press and primes the master playlist (one-shot, 60 s) and connections.
- Ad-free: the token (`AccessTokenInfo`: turbo → subscriber → hide_ads/show_ads) wins when it says anything, trusted
  only for the login's own token; otherwise Helix `GET /subscriptions/user` (only when the app login is the same
  account as the twitch.tv login and has the scope) and the website GQL read in parallel, ≤ 2.5 s wait. A wrong
  "ad-free" costs ads, so unknown = ads possible. Subscriber/Turbo token shape never seen (fails safe).
- Media3 waits a full `TARGETDURATION` (Twitch says 6 for 2 s segments) before reloading → `tightenTargetDuration`
  on every media playlist. Media3's speed control is replaced by `LiveSpeedControl` around `CatchUp` (stepless,
  proportional, max speed setting 1-1.5, default 1.15); Media3 keeps `playbackParameters.speed` at 1.0, so stats read
  `LiveSpeedControl.last`. Phone-clock error from usher `SERVER-TIME` and non-cacheable `Date`s (`ServerClock`).
- **Latency governor** (`LatencyGovernor`, per session): floor from stream timing (prefetch → 1 s; parts →
  PART-HOLD-BACK; complete segments only → 3.5 s or HOLD-BACK; +0.5 s proxy/tile; complete-segment floor during
  ad breaks; user floor 1/2/3 s). Starts floor + 0.5 s (Low) so a session proves 1.5 s before 1.25/1 s (user
  complaint: stalls below ~1 s). Raises on stalls, arrival lag (what physically bounds latency at the edge), slow
  throughput, thin buffer; steps down slowly; cap 5 s / 10 s. Raised targets are realised by a longer rebuffer wait
  (`GovernedLoadControl`), HoldingBack (slower than 1×) and new items' start position — not a bigger min buffer
  (for live the buffer can't exceed the distance to the edge). `LatencyMemory`/`BandwidthMemory` remember per
  network for 30 min, kept across launches by `PlaybackMemoryStore` (bandwidth taken back up to 12 h old).
- `LiveBandwidth`: downloads paced at the broadcast rate don't lower the estimate (Media3's meter would drop Auto
  to 160p at the live edge). Quality per network (Wi-Fi Auto, mobile 480p) via `setMaxVideoSize` (no reload);
  audio only needs the master restriction → reload. Buffer: min 20 / max 30 s, back buffer 0, 48 MB; tiles 10/15 s.
- Resilience: network errors retry forever (1-5 s); 403/410/expired → fresh URL; offline → wait for network;
  `Failed` after 5. Reloads (refresh, audio only; not lurk, see `handoff/2027-01-01-seamless-lurk-switch.md`) use the seamless second-player hand-over; the Low-latency
  toggle reloads plainly (prefetch rewrite is global in `rewritePlaylist`).
- `ProgramTimeDrift` corrects latency after streamer reconnects. Assumption (Media3 source not checked): Media3 keeps
  only a playlist's first PDT, so `currentLiveOffset` keeps an outage until reload. `arrivalLagMs` relies on
  `Window.positionInFirstPeriodMs` and the HLS period/PDT mapping: re-check on Media3 updates.
- `SyncedAudioSink` splices 16-bit PCM to keep audio on the picture's clock (pops / A/V desync during ad blocking).
- Lurk = lowest video + volume 0 (+ optional folded video), not audio only: unknown whether audio-only counts as a
  viewer. Guests' chat is anonymous IRC (`justinfan`, one connection for all channels).
- Player UI: gestures (tap waits ~300 ms only when double/triple has an action; no double-tap left/right since there
  is no rewind; seek behind live is respected but has no UI), pinch-zoom 1-4×, resize modes, cutout via Compose
  insets (targetSdk 35+ forces ALWAYS). PiP black flash fixed by `movableContentOf` for the player box; mini player
  ⇄ channel still creates a new surface (needs one app-level video host, also for a shared-element morph).
  SurfaceView ignores rounded clips (square corners while minimizing).
- `pauseForOtherAudio` off → `CallPause` pauses for calls (API 31+ only).
- Untested on a device: latency targets (1.5 → 1.25 → 1 s on Wi-Fi; raises on mobile; plausible arrival lags
  0.3-0.8 s), prefetch playback, catch-up audio quality, clock correction, airplane mode / token expiry / Wi-Fi ⇄
  mobile recovery, seamless reloads, drift after a streamer reconnect ("Program times jumped"), PiP in/out, pinch
  with SurfaceView, cutouts, gesture timing, start-time gain ("Stream found in N ms (started early)"), audio pops on
  1440p with ads, whether a 160p lurk session counts as a viewer.

## Ad blocking (details in `docs/ad-blocking.md`)
- Toggle (off by default) + per-channel Support mode (plays ads, sends no ad beacons — unknown whether that credits
  the streamer). During a break: go on with the segments of an ad-free copy (another player type; `AdSplicer`, by
  what is in them); else switch the whole stream to a copy; else go on from the stream's recording; else wait.
- Opt-ins: twitch.tv web login for playback (Authorization only to gql.twitch.tv) and a third-party proxy URL
  behind a risk dialog (proxy first if both set). Ad filter keeps running on ad-free streams (catches a wrong guess).
- Empty `#EXTINF` titles count as ads only in playlists that use `live` titles (a proxy's rewritten playlist must not
  be cut to nothing); an open DATERANGE marks no segments (titles decide).
- Whole-stream switch is gapless: `SwappablePlayer` (`ForwardingSimpleBasePlayer.setPlayer`, `@UnstableApi` — a Media3
  update could change its diffing; `MediaSession.setPlayer` wouldn't move the surface) keeps one Player for session/notification/PiP/UI; the new player is aligned by
  program date-time 0.5 s ahead, the surface handed over; 12 s timeout → old switch. Low-RAM devices keep the old
  switch. Another rendition's backup is switched to outright, never spliced (pops). Blocked ads are never downloaded
  or reported as watched. Hermes `commercial` starts the backup search early (let go after 30 s).
- Untested on a device: everything — PDT
  alignment between copies (logged jump sizes), which backup players are ad-free today, the persisted query hash,
  stall watchdog thresholds, the hand-over (black frame? next step: two stacked SurfaceViews), notification during a
  switch, the proxy path with a real proxy.

## Login and web sessions
- One login path: device code; the verification page opens in an in-app WebView (Twitch's /activate → /login →
  /activate happens there), browser fallback with the code. Pending code persisted encrypted (`PendingLoginStore`),
  resumed after the app is killed. No automatic return after approval in the browser (Android blocks background
  activity starts). Twitch's assetlinks verify its app for all twitch.tv URLs, so `Browser.kt` opens a browser by
  package; non-channel twitch.tv routes are sent to the browser, not opened as channels.
- One login: the in-app approval always keeps the WebView's `auth-token` as the web login (read only after approval,
  kept only if `/oauth2/validate` names the same user ID as the device-code login), then wipes all WebView storage.
  Browser approvals can't bring it: Settings › twitch.tv login asks for it once.
  Android has one cookie store per process: login, channel page and signed-in pages wipe on open and close, plus a
  marker file swept at start (crash). Presence uses its own androidx.webkit profile when `MULTI_PROFILE` exists.
  Never log out inside a signed-in page (Twitch would revoke the app's web token).
- Re-login keeps the old login until the new one is approved. GrapheneOS applies network access at process start:
  "Unable to resolve host" after granting it needs a force-stop (`NetworkDiagnostics` says so).
- Untested on a device: login in the WebView (captcha, 2FA, passkeys; Google/Apple sign-in won't work), expired-login
  note, re-login banner, signed-in pages logged in on both sites, cookie isolation after kill/restart.

## Chat
- `ChatSource`: EventSub when logged in, anonymous IRC otherwise (also for first-time/returning flags when logged in;
  assumed EventSub message IDs equal IRC `id`). Reconnect with backoff, gap fill from recent-messages (robotty, only
  if Settings › Chat history allows), `ChatNetworkWatcher` drops sockets on network change. `NetworkMonitor`
  (playback) is separate on purpose; merging needs the network identity in `NetworkMonitor`.
- `ChatReducer` (pure): stacking (same viewer + reward + text + room within 90 s), gift grouping, dedupe, room-scoped
  clears, backfill. Room v2 chat log is a cache (destructive migrations; 10,000/channel, 150,000 total).
- Shared Chat: `channelId` = room it arrived in, `sourceChannelId` = room it was written in; emotes resolve per room.
- Polls/predictions/redemptions via EventSub need the broadcaster's token → own channel only; viewers get them from
  Hermes. Pinned messages via Helix need a moderator scope. Watch streaks: "watched" after 10 min (a guess); the
  reminder offers one-tap Lurk, never automatic (Android 12+ blocks background playback starts) unless the
  background lurk (on by default, needs the battery-optimisation exemption) can start; reminders respect quiet hours, lurks only "No checks".
- Channel points: balance/claims via website GQL with the web login (claims may need Client-Integrity →
  "Claim on Twitch's page"; opt-in accessibility auto-click `BonusClaimer` in an unattached WebView — may need a 1 px
  attached view; `.claimable-bonus__icon` not re-checked). Redeem via raw `RedeemCustomReward` (error codes other
  than NOT_ENOUGH_POINTS guessed). With the Hermes user topic live, no 5-min polling.
- Event cards dismissed in the list are per screen; banners' dismissals persist (48 h).
- Untested on a device: all cards/banners/blur/taps, Shared Chat as a viewer, GQL points hashes, block/unblock,
  network switches, streak worker + `uv_lurk=1` deep link, Room v2 migration on an existing install, redeeming,
  background lurk start from the worker (Android 12-16), ChatStack layout with the keyboard.

## Watch streaks (`streaks/`)
- Lists (watch_streaks DataStore, account data cleared on logout; `offer_lurk`, `notify_kept`, `show_on_feed`,
  `auto_save` survive it): the watch streak list (`channels`, flame above the chat) and the auto-lurk list
  (`lurk_channels`, headphones), which `StreakWorker` only looks at while auto-lurk is on.
- `StreakStatus.of` (pure, `StreakStatusTest`): Kept (bonus during the session, or the count rising from a value read
  during it), Unconfirmed, AtRisk, Missed (offline, savable within 24 h, count ≥ 3 or unknown), Saving; null offline
  within `NEW_STREAK_GAP_MS` (may be restarting). Offline, Twitch's answer read ≥ 30 min after the last sighting
  (`after_`, `readAfterStream`: `RewardList` plain, then with `shouldIncludeAllSuspendedStreaks`) decides: Intact →
  Kept, Suspended → Missed with its count, Lost → nothing. A failed second read stores nothing. Read by Following and
  by `StreakWorker.missed` (for Missed and for Unconfirmed, so a watch here that didn't count is still saved).
  Assumption, unverified live: the plain query leaves suspended streaks out; the debug line "After the stream in …"
  shows both answers.
- History for the user (`history_<channel>`, `StreakHistory`, pure): noted by `WatchStreaks.note` inside the same edit that changes
  the records (`storeCount`, `recordKept`, `recordAfter`); without the key it is made from the older records. `best_` outlives
  the 100 kept events, `name_` is the channel as last looked up. `records()` feeds the Watch streaks window.
- Count history: `streak_prev_` = "millis:count" (`streak_prevcount_` from older builds still read).
- `StreakWorker` (~15 min, plus `runSoon` = unique one-time work appended after a running one, when a background
  lurk or save ends): live streams whose streak is still to keep first, then missed streams (unseen streams adopted by
  `ViewerGql.lastStreams` and their VOD, saves confirmed/retried, then save or notify), then the lurks by turns; `LurkPlan.order` (streak-needed streams, streak list first, longest running first, 11 min played
  each; then the auto-lurk list by least `lurked_` time per percent of lurk priority, `lurk_percents`) into up to 2 lanes (`LurkPlan.slotFor`); a Streak pick
  replaces a Balance lurk when no lane is free. No lurks in quiet hours set to "No checks" (the consent dialog says so); saves go
  on. Reminders are posted before they are marked; held while auto-lurk is on and a background player is busy.
- `BackgroundPlayer`: up to `LurkPlan.MAX_CONCURRENT` = 2 lanes (Twitch credits 2 channels at once), minus one while
  the app's own player has a stream; lurks (`lurk:<id>`) and the save (`save`) share them, same start rules
  (`AutoLurk.blocked`; the exemption isn't needed while the app is on screen). Lurks play in their own ExoPlayers
  (`LurkService` = foreground holder), not `PlaybackService`; see `docs/handoff/2026-12-10-project-thread-bdi7wg.md`.
- Missed saves (`StreakSaver` / `StreakSaveService`, auto with `auto_save` for the streak list or with auto-lurk on):
  the VOD for 6 min, else `SaveTarget.Clips` (Helix clips in `clipWindow` = start − 2 min … first offline sighting
  `offline_`, capped at last sighting + 30 min; no `video_id`; ≤ 5, one played to its end is taken to be enough).
  Failures: `save_failed_<channel>` (only the service writes it; telling the user clears it). Following › Save
  without a VOD opens the first clip; `VideoPlayerViewModel` counts clip time played (speed included) and calls
  `vodWatched(target)` when it ends having played its length. Notifications say clip vs past broadcast.
- Live again before the save (`WatchStreaks.begin`): the missed session and all its records move to the keys of `<channel>_owed`.
  The functions for a missed stream take that ID (`WatchStreaks.owed`) in place of the channel's; the count, bonus and
  watched stream stay the channel's. `StreakWorker.saveOwed` handles it before the lurks, for live channels too.
- Saves are reported (`ReplayReporter`): spade `video-play`, `n_second_play`, then `minute-watched` (15 s in, every 60 s; a clip's
  `clips_minute_watched` 9 s in), and for a past broadcast `updateUserViewedVideo` every 20 s.
- Unknowns: Twitch's recovery rules come from third-party guides (5 min of VOD, 24 h, streaks ≥ 3; one whole clip);
  whether the app's player counts for Twitch; a stream that plays but never counts is re-lurked every ~11 min.

## Emotes and cosmetics
- 7TV / BTTV / FFZ (API shapes checked live 2026-11-23/25; fixtures are trimmed real responses). Precedence: channel
  7TV > BTTV > FFZ > global 7TV > BTTV > FFZ; exact case-sensitive words. BTTV zero-width = Chatterino's list; BTTV/FFZ
  modifier emotes stay text. Animated = WebP, GIF below Android 9.
- Disk cache + conditional re-checks (BTTV If-Modified-Since, FFZ ETag; 7TV has no validators and xQc's set is
  2.4 MB). "Usable here" for Twitch = `GET /chat/emotes/user?broadcaster_id=` minus other channels' follower emotes.
  No Helix lookup by emote ID → anonymous GQL `emote(id:)` for info cards. After follow/unfollow call
  `emotes.refreshTwitch()`.
- Background pre-load: ≤ 300 images/channel, ≤ 1,200/run, 6 channels/run, each ≤ once per 20 h, Wi-Fi only by
  default, not while the app is in use; bounded by Coil's default disk cache (a bigger one needs `UltravioletApp`).
- 7TV EventAPI: live set changes, personal emotes (kept app-wide, bounded), paints and badges (cosmetics arrive once
  per connection, so the catalogue outlives users). Paint brushes are placed per name box (Compose sizes a span's
  `ShaderBrush` to the paragraph); image paints = first frame; only the first shadow. BTTV socket: only
  `lookup_user` personal emotes; never `broadcast_me`. GIF previews: https only (IP exposure warned); Tenor via
  og:image on `*.tenor.com`, oEmbed fallback.
- Not done: FFZ/BTTV/Chatterino badges, BTTV Pro badge/username effects, animated image paints, `placeNamePaints`
  for card history, favorites unusable in a channel are hidden there.
- Untested on a device: emote sizes/zero-width stacking, picker (jump row, long-press menu), `onQuickTap` vs
  long-press/swipes, pre-load worker with the app closed, disk-cache key hits, paints placement, BTTV personal emotes.

## Live events (Hermes, 7TV, website GQL)
- PubSub is gone. One Hermes socket for the app (`wss://hermes.twitch.tv/v1`, web client ID), anonymous unless a twitch.tv web
  login exists. Verified live: subscription IDs ≤ ~36 chars, 100 topics/socket OK, a bad token keeps the socket
  anonymous. Anonymous topics OK: polls, predictions, hype train, pins, community points channel, raid,
  video-playback-by-id, stream-chat-room, sub gifts; `community-points-user-v1` needs auth. Initial state from
  website GQL (max 15 root aliases, `streams(first:)` ≤ 30). `recoveryUrl` unused (undocumented).
- Raids: only outgoing (incoming are chat cards); follow once, within 60 s, never own channel or dismissed. On by default;
  background lurks and the player out of sight follow too (`handoff/2026-12-30-raids-while-lurking.md`).
  `raid_cancel_v2` never seen (else the banner goes after 60 s silence). Stream-down plays out the buffer (≤ 30 s)
  then stops. Hermes viewer count wins over Helix for 2 min. Clip cards from link recognition + Helix/GQL, not
  `chat_rich_embed` (rare, live only, no duration). Gifted-sub totals from chat notices (Hermes has none).
- Own channel keeps EventSub; mods/broadcaster keep the Helix pin banner (refreshed on Hermes pin messages).
- Untested: all UI, authenticated Hermes and points topic, poll/pin messages, reconnect frames, 7TV set switches.

## Moderation, stream manager, OBS
- Mod UI only after `ModRoles.canModerate`. Deletes without undo; timeouts/bans undo = unban; everything asks
  first (`ModQuestions.kt`). Bot
  wave: 60 s window, 300 ms spacing, 10 s on 429. Spike detector uses "first-time chatter" only with ≥ 24 h of local
  history; lockdown = followers-only 10 min + emote-only, restored exactly. Mod log/AutoMod/suspicious users only
  cover what arrived while followed (no API for older). `ModError` matches Twitch's English texts loosely. Pins poll
  Helix (no EventSub type).
- Stream manager: Twitch returns 403 for redemptions of rewards not created by this Client ID (shown with Hide;
  rewards can be copied). `RewardDraft` always sends both halves of limit pairs. Activity feed in memory only.
- OBS (obs-websocket v5, `ws://` only): network security config permits cleartext globally and pins Twitch domains
  to HTTPS (per-host rules can't express user-typed hosts); the form warns for non-local addresses.
- Open: OBS studio mode/transitions/scene items/replay buffer/volume; chat in the stream manager; Hype Train.
- Untested: everything against real Twitch and OBS (EventSub payloads from docs; all 8 mod types accepted?).

## Navigation, UI, presence
- Start screen: Following / Browse / Moderation pager with own floating tab bar. Thumbnails keyed "URL#epoch"
  (Coil 3 doesn't revalidate by HTTP headers). Tag search via GQL `freeformTags` (first 30 only; a second page gets
  `IntegrityCheckFailed`), Helix search fallback (never run for real). Not checked: tag search inside a category.
- Motion: Compose follows the system animator scale; only Coil's crossfade needs `animationsOff`. Stream info fold
  state per orientation for the app's run (not persisted, to avoid a jump on open).
- Twitch presence (opt-in): Twitch's own page in a muted 160p WebView tile drawn behind NavHost (never seen;
  panel from a channel's ⋮ menu), desktop site by default; presentation script, plus clicks on the cookie banner and
  mature/content-classification gates only (`PresencePage.GATE_SCRIPT`, Twitch's `data-a-target` names unverified). Unverified: whether it still
  plays behind the app, logged in by cookie, `localStorage` keys `video-quality`/`video-muted`, playing in
  background, whether points/streaks accrue. Estimated 90-225 MB/h (not measured).
- Untested: start screen feel, swipes vs pinch/taps/minimize, nav transitions, pinch-to-zoom grids, debug share sheet.

## Building and testing
- `./gradlew test :app:assembleDebug :app:lintDebug` (458 tests at the last full run, 1 skipped:
  `LiveServicesCheck`, opt-in with `UV_LIVE_CHECK=<live channel ids>`). Lint: only the old `DataExtractionRules`
  warning. Container: `ANDROID_HOME=/root/Android/Sdk` when present; Maven Central sometimes answers 429 (retry);
  no KVM, so no emulator. `ObsClientTest` "identifies with the password…" is flaky under load.
- Entry points: `scripts/run.ps1` (the runner) via the `.cmd` (Windows) / `.sh` (Linux/macOS) files in `scripts/`
  (docs/DEVELOPMENT.md "Scripts"); the `.cmd` files were never run here (no PowerShell in the container); on
  Windows, `sdkmanager.bat` splits `platforms;android-37.1` at ";" (worked around via `android.exe` and a temp .cmd).
- Publishing runs the tests on Windows: a unit test that writes a DataStore more than once uses `testDataStore`, since the
  normal one can't replace its file there (Android version 0 in unit tests). `EXIT /B` after `pause` needs the code spelled out.
- Lint traps: an indexed assignment with a trailing comma inside the brackets made `lintAnalyzeDebug` hang 30+ min;
  if lint hangs, look for unusual syntax. `WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST` is restricted in webkit
  1.18 (removed). androidx.webkit requires `onRenderProcessGone` on every WebView (`WebViewCrash.handle`).

## Ideas
- Playback: rewind UI ("watch from further back"); measure the segment boundary gap with a TransferListener; pre-warm the backup at the first "stitched"; switch back at the
  DATERANGE end; gapless quality changes; show switch jump sizes in stats; skip the seamless switch on slow links.
- Chat/live: refresh the rewards sheet from Hermes reward updates; automatic rewards (other mutations); viewer voting
  on polls/predictions (needs integrity; could host Twitch's UI); 7TV presence posting (needs 7TV login); join chat
  while lurking to learn whether app viewing counts for streaks; Tenor v2 API key; emote cards for guest picker headers.
- Discovery: import guests' follows from a public list; recommendations from watch history; leaderboards.
