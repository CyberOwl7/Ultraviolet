# Ad blocking: how it works and where the ideas come from

Ultraviolet's ad blocking follows the approach of [TwitchAdSolutions](https://github.com/pixeltris/TwitchAdSolutions)
(`vaft` script, v37, MIT licence), adapted from a browser userscript to a native ExoPlayer app. No code was copied;
the techniques and the values Twitch uses (player types, query hash) were. **That project was archived on
2026-03-05**, so its values were last checked then: Twitch changes these regularly.

## How Twitch serves ads
- Ads are *stitched* into the live HLS media playlist (server-side ad insertion). Ad segments have an `#EXTINF`
  title other than `live` (e.g. `Amazon|…`), and the break is described by `#EXT-X-DATERANGE` entries of class
  `twitch-stitched-ad` (ID `stitched-ad-…`, `X-TV-TWITCH-AD-ROLL-TYPE` PREROLL/MIDROLL). `vaft` simply looks for
  the substring `stitched`.
- Whether a viewer gets ads depends partly on which player asks for the stream (`playerType` and `platform` in
  the `PlaybackAccessToken` GraphQL request).

## What Ultraviolet does (`core/twitch/.../playback/`, `app/.../playback/AdBlocker.kt`)
| Step | Ultraviolet | From `vaft` |
|---|---|---|
| Main stream | requested as `popout` (web) | `ForceAccessTokenPlayerType = 'popout'` |
| Token request | persisted query hash `ed230aa1…`, random 32-char `X-Device-Id`; full query text if Twitch no longer knows the hash | same hash and device-ID format |
| Detecting a break | ad segments (title ≠ `live`, an empty title among `live` ones, or inside a stitched-ad DATERANGE with an end); "stitched" anywhere starts the backup search early | `AdSignifier = 'stitched'`; every segment without `,live` is an ad |
| Announced breaks | Hermes `video-playback-by-id` `commercial` (`length`, `scheduled`; seen live 2026-11-26; how soon the ads follow it in a viewer's playlist is unverified: this project's test machine gets no ads) while the channel screen is open: `AdBlocker.breakAnnounced` starts the backup search before the ads reach the playlist (let go again after 30 s if no break shows), and the countdown uses that length when the playlist gives no end | – (the web player has the same socket) |
| Backup copy | `embed` (web, source), `popout` (web, source), `autoplay` (android, 360p), first one without ads; remembered for next time | `BackupPlayerTypes`, `platform: android` for autoplay |
| Quality of the backup | the first candidate with the main stream's own quality (same name and height: the same rendition); else the clean one closest to it (highest first, never above); follows the main stream's quality when that changes mid-break (same player's copy, no new token) | `getStreamUrlForResolution` (closest), per request |
| Using the backup | **0.** a backup in another rendition than the main stream's (e.g. 1080p for a 1440p stream) is never spliced in: another encoder's segments have other timestamps and sound, and the splice is heard (pops, sound off the picture, a format change mid-stream); it plays outright (2.), unless the phone can't run a second player (low RAM), where splicing beats a reload. **1.** fill ad slots in place with the backup segment of the same moment (by `PROGRAM-DATE-TIME`), keeping segment numbers and discontinuity markers; **2.** if that doesn't line up, switch the player to the backup stream and watch the main stream in the background, switching back once it no longer says "stitched" | `vaft` swaps the whole media playlist for the backup's; ExoPlayer needs consistent segment numbers, hence 1 first and 2 as a whole-stream switch |
| The main session meanwhile | while a backup plays outright, the main stream's lowest quality playlist is checked every 2 s (out of sight); a pre-roll's ad segments are fetched there, one per check, so Twitch moves that session on | – |
| Sound across splices | `SyncedAudioSink` (in front of Media3's DefaultAudioSink, which only re-aligns jumps over 200 ms): overlaps dropped, gaps filled with silence, a 6 ms fade-in at the splice, so sound and picture stay in step through ad pods and filled slots | – |
| No ad-free copy | ad segments cut from the playlist (only at its ends, renumbering the head); the stream waits, and once the picture has stood still 1.5 s a small note at the top gives a countdown (never an overlay over the video) | `stripAdSegments` (`IsAdStrippingEnabled`) |
| Pre-rolls | one ad segment per playlist refresh downloaded and discarded, so Twitch moves on to the live stream | `if (!IsMidroll) fetch(adSegment)` |
| Low latency | `#EXT-X-TWITCH-PREFETCH` dropped while the playlist ends in ad slots (they can point at ads), put back once it ends in live segments; a DATERANGE of a break that is over no longer turns prefetch off (`AdFilter.adUpcomingOrOngoing`) | stripped only from playlists with ads |
| Backup lag | the newest ad slot often has no backup segment yet (the backup runs a moment behind): its playlist is fetched right then (800 ms max) and polled every 0.5 s during a break; the first playlist of a break waits up to 0.7 s for a backup still being looked up rather than end early; empty slots only at the tail count as replaced, not paused, and don't count towards a whole-stream switch | backup playlist fetched with every main playlist request |
| Backup tokens | each player's master playlist kept 8 min and reused across breaks, fetched again on errors or ads; the likeliest one resolved when a stream starts (ready for pre-rolls) and renewed in the background before it expires (checked every 2 min), so any break finds it ready; 4 s per candidate; a copy that already announces ads only as the fallback; a backup that gets ads keeps its live segments while another is looked for; kept 30 s after a break in case a second pod follows | `BackupEncodingsM3U8Cache`, refetch when the cached copy has ads |
| Missing times | ad segments without `PROGRAM-DATE-TIME` get one counted on from the last (as Streamlink does), so they can still be filled | – |
| Frozen playback | watchdog: position stuck 5 s while it should play → jump to live edge; again within 30 s → reload | `PlayerBufferingFix` (pause/play, or reload) |
| After a paused break | reload only if playback got stuck | `ReloadPlayerAfterAd` (always) |
| Switching copies | seamless: a second player loads the other copy paused and silent, is moved just ahead of what's on screen by `PROGRAM-DATE-TIME`, and takes over the surface, sound, catch-up state and media session when the first player gets there (see "Seamless switch" below). Fallback (error, 12 s, low-RAM phone): the old reload in place, last frame held, at the latency target | `vaft` swaps the playlist under the web player |
| Ads in the backup copy that plays outright | cut, and another player's copy looked for (every 5 s at most) and switched to the same way | `vaft` looks for another backup on each request |
| Latency during a break | while a break lasts, the latency target's floor is that of a stream without prefetch (3.5 s for 2 s segments: prefetch is off around ads, and an ad-free copy's newest segment is often missing); the player eases out towards it (≤ 0.05× slower) instead of stalling at the tail. Stalls of a break waited out on purpose (Paused) don't count against the connection, and segment arrival times aren't measured during a break (`LatencyGovernor`) | – |
| Latency after a break | when a break ends (or playback switches back), `LiveRecovery` checks how far behind the target it is: a skip inside the buffer or a jump to the target instead of minutes of catching up | – |
| Expired tokens | a refresh, a 403 / 410 or a link past the token's `expires` gets a fresh usher URL (same login / proxy rules), and the ad blocker forgets a backup it had switched to | refreshes the token on reload |

## Opt-in extras (Settings)
- **twitch.tv web login** (`vaft` forwards the page's `Authorization` header): the `auth-token` cookie, captured
  from twitch.tv's login page in a WebView (whose cookies are wiped right after) or pasted, stored encrypted
  (`WebLoginStore`) and sent as `Authorization: OAuth …` to `gql.twitch.tv` only. Turbo and channel subs then
  make the stream ad-free. If Twitch rejects it (401/403, or an error instead of a token), the request is
  repeated anonymously and the chat says so. When the token Twitch returns says the stream is ad-free for this
  account (`subscriber` or `turbo` true, `hide_ads` true or `show_ads` false in the token's `value`; read
  defensively by `AccessTokenInfo`, unknown counts as "ads possible"), that stream is played as is: no proxy, no
  backup prepared for pre-rolls, and the player says why ("Ad-free: subscribed"). The filter still runs, so ads
  that turn up anyway are handled as usual. If the token says nothing about subscription and Turbo (fields gone),
  the website's own read decides instead (`user.self.subscriptionBenefit` / `currentUser.hasTurbo`, asked in
  parallel and cached per channel, `gql/ViewerBenefits.kt` + `AdFreeDecision`); the account's answer also wins over an
  explicit "not subscribed, no Turbo" in the token: since late 2026 tokens say that for subscribers too, yet Twitch
  serves them no ads (checked with the proxy off), so a subscribed channel plays directly instead of via the proxy.
- **Third-party proxy** (TTV LOL / luminous style, the format Xtra uses: `https://…/$channel…`): the master
  playlist comes from the proxy (`PlaybackResolver.liveViaProxy`, no cookies or tokens sent); falls back to Twitch
  directly when it fails. Skipped when the twitch.tv login already gets the stream ad-free (`StreamSource`).
  Off by default, behind a dialog listing the risks (privacy, trust, reliability, terms). No proxy URL is built in.

## Deliberately not adopted
- **`Client-Integrity` header**: `vaft` forwards the one Twitch's website computes; a native app has none.
- **HEVC master-playlist rewrite**: Ultraviolet only asks for H.264 (`supported_codecs=h264`).
- **Blank MP4 for ad segment requests**, **`parent_domains` removal**, **ad click-tracking URL removal**: browser
  player details that don't apply here.

## Seamless switch (`StreamSwitcher`, `GaplessSwitch`, `SwappablePlayer`, `SeamlessSwitchOps`)
In-place slot filling stays the first choice (it was always seamless); the whole-stream switch is the fallback for
breaks it can't fill, and the way back after them.
1. `AdBlocker` asks for a switch (`switches`). The service's `StreamSwitcher` builds a second ExoPlayer (same data
   sources and ad filter, `BufferPolicy.MAIN`, its own load control) without audio focus, muted, paused, without a
   surface and with its speed gate off (`PlayerSpeedGate`: 1x, no stall counting), and prepares the other copy.
2. Every 100 ms `GaplessSwitch.next` looks at both players in the stream's own time (window start PDT + position):
   - not ready: wait; an error or 12 s: give up → the old reload in place;
   - the playing one stands still (a break being waited out, a stall, paused) or there are no PDTs: swap now;
   - the new one is up to 1.5 s ahead: swap when the playing one gets there (timed with its catch-up speed); further
     ahead (the playing one lags far behind live): swap now, jumping forward;
   - behind: seek it to 0.5 s ahead of the playing one once it has loaded that far plus a margin (half what the
     playing one has buffered, 0.25-1.5 s), then the previous rule; if its copy lags so that this can't be had
     within 6 s, take the furthest it can (a short jump back, no rebuffer).
3. The hand-over: speed gates swapped (the catch-up state carries over), track-selection limits and volume copied,
   audio focus handled by the new player, the surface moved (the old player lets go first; ExoPlayer blocks until
   it has), the new one set playing, then `SwappablePlayer.forwardTo` makes it the session's player (Media3's
   `ForwardingSimpleBasePlayer` reports the differences to the controllers) and the old one is released. If the old
   one wasn't playing (a pre-roll, a stall) the startup skip lines the new one up with the target.
4. While both load, `AdBlocker` tells their playlists apart by URL (`copies`): the copy being left is only filtered.
5. Never closer to live than the latency target: when the new player is far ahead (the old one lags), it is first
   moved back to live minus `LatencyGovernor`'s target (`GaplessSwitch.next(maxProgramMs)`), then swapped.

The same hand-over serves **reloads** (`StreamSwitcher.switchTo(url, force = true, fallback)`): a refresh with a
fresh usher URL / token, and audio only or lurk mode on or off (the new player's master playlist is restricted
differently; the same URL is forced through). The fallback there is the plain reload (`PlaybackResilience.reload`),
used when the player is in an error, on a low-RAM phone, or when the new player isn't ready within 12 s. Turning
Low latency on or off still reloads plainly: the prefetch rewrite applies to both players' playlists at once.

Not verified on a device (no emulator here): whether the SurfaceView keeps the last frame between the old
player letting go and the new one's first frame on every device (no black flash expected, as nothing recreates the
surface), the audio gap at the swap (expected: an AudioTrack start, tens of ms), and how precisely Twitch's copies'
PDTs line up (the in-place filling relies on the same, within 1 s).

## Not done yet (from the 2026-11-25 comparison with vaft v37)
- Done since: the backup's quality per request, empty titles, DATERANGEs without an end (they announce a break
  but mark no segments: "everything after the start" would cut the stream itself; titles decide there, as in
  vaft), another copy when the backup that plays outright gets ads.
- The switch back to the main stream waits until its playlist no longer says "stitched" (as vaft); starting the
  switch back near the break's announced end would need the main path to ignore ad segments left at the head of
  the playlist, or it switches straight back to the backup.

## Known limits (from `vaft`'s issues.md, likely to apply here too)
- Which player types Twitch leaves ad-free changes; when all get ads, the stream waits out the break.
- Switching streams outright is seamless when the second player gets ready in time; otherwise it costs a short
  rebuffer (the picture holds its last frame meanwhile). Multi-view tiles still don't use backup copies at all.
- Streams can briefly look offline around ads (cause unknown upstream).
