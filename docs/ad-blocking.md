# Ad blocking: how it works and where the ideas come from

Ultraviolet's ad blocking started from the approach of [TwitchAdSolutions](https://github.com/pixeltris/TwitchAdSolutions)
(`vaft` script, v37, MIT licence, archived on 2026-03-05), adapted from a browser userscript to a native ExoPlayer
app. What Twitch does today comes from projects that go on measuring it: [Purple AdBlock](https://github.com/arthurbolsoni/Purple-adblock)
(`docs/server/behaviors.md` and `docs/findings`, December 2026; its entries are named B-… below) and the forks
[Helli24/TwitchAdSolutions](https://github.com/Helli24/TwitchAdSolutions) and
[ryanbr/TwitchAdSolutions](https://github.com/ryanbr/TwitchAdSolutions). No code was copied; the techniques and the
values Twitch uses (player types, query hash) were. **Twitch changes these regularly.**

## How Twitch serves ads
- Ads are *stitched* into the live HLS media playlist (server-side ad insertion). Ad segments have an `#EXTINF`
  title other than `live` (e.g. `Amazon|…`), and the break is described by `#EXT-X-DATERANGE` entries of class
  `twitch-stitched-ad` (ID `stitched-ad-…`, `X-TV-TWITCH-AD-ROLL-TYPE` PREROLL/MIDROLL).
- Whether a viewer gets ads depends partly on which player asks for the stream (`playerType` and `platform` in
  the `PlaybackAccessToken` GraphQL request), whether it is signed in, and the account.
- Every token and every load of a master playlist is a session with ads of its own. A new one starts with ads; one
  that has been open since before a break often has none, and goes on answering for about 95 minutes.
- Mid-rolls are announced one to three playlists ahead, behind the prefetch lines. The ads then push the stream's own
  segments out; after the break they stay at the front of the playlist for another 14 to 38 s, with the stream
  going on behind them. Twitch sometimes stops adding anything during a break.
- `#EXT-X-TWITCH-LIVE-SEQUENCE` numbers the segments of the broadcast, the same in every session. Times
  (`PROGRAM-DATE-TIME`) and media sequence numbers are each session's own and shift with its ads.
- The recording Twitch makes of a stream while it is live (`/vod/<id>.m3u8`, 10 s segments, 4 to 14 s behind) has no ads
  in it. In Purple AdBlock's count (B-072) 155 of 217 channels had one, and it was clean in all 43 breaks looked at. Signed out, 35 of
  44 breaks had no clean live copy.
- Since December 2026 some viewers get past broadcasts from `/v1/vod/` playlists with ads stitched in, others the
  plain files (Helli24, 68.23.0).

## What Ultraviolet does (`core/twitch/.../playback/`, `app/.../playback/AdBlocker.kt`)
| Step | How |
|---|---|
| Main stream | Asked for as the player embedded in websites (`embed`, web, no device ID), which Twitch starts with ads less often (B-076: 0 of 221 loads in the afternoon and 5 of 32 in the evening, where signed-out loads asked as the website had one at up to half). It doesn't help while a channel is in a run of pre-rolls, which every viewer then gets (B-075); the copies are for that. If Twitch refuses that, as `popout` as before, and for the next 30 minutes straight away. |
| Token request | Persisted query hash `ed230aa1…`, random 32-char `X-Device-Id` (not for `embed`); the full query text if Twitch no longer knows the hash. |
| One session | Loading a stream again that is already open (after a switch, audio only, falling out of the playlist) hands the player the master playlist it had (`AdBlocker.keepSession`), so Twitch doesn't start a new session with new ads. A refresh or an error still gets a new one. |
| Detecting a break | Ad segments (title ≠ `live`, an empty title among `live` ones, or inside a stitched-ad DATERANGE with an end). Announced ads start the search for a copy before the first one is there. |
| Announced breaks | Hermes `video-playback-by-id` `commercial` (`length`, `scheduled`) while the channel screen is open: `AdBlocker.breakAnnounced` starts the search even earlier (let go again after 30 s if no break shows), and the countdown uses that length when the playlist gives no end. |
| Ad-free copy (`BackupStreams`) | The same stream as other players: as a visitor the popout player, a PlayStation's and the embedded one first, the phones' last; signed in, Twitch's Android app first and then those (see "Measured"); a PlayStation first when the stream starts with ads. Up to three are asked at once, 200 ms apart; the first clean one in the stream's own quality wins, another quality waits 0.7 s for a better one. The one that worked is tried first next time. |
| Kept ready | The two likeliest copies are opened when a stream starts and read every 2 minutes while it plays, so a break costs one playlist request, and they are sessions from before the break. A copy with ads is read again later; only one that keeps having them for a minute is replaced. |
| Playing through a break (`AdSplicer`) | See below: the playlist goes on with the copy's segments where the ads would start and returns to the stream's own where it has them again. Low-latency segments go on too, so the distance to live stays. |
| Copy a moment behind | Its playlist is read every 0.5 s during a break, and right then when the player's playlist lacks the next segment (800 ms at most). A break's first playlist waits up to 0.7 s for a copy still being looked up, 3 s when the stream starts with ads (nothing plays yet). |
| Another rendition | A copy in another quality than the stream's (e.g. 1080p for a 1440p stream) is never spliced in: another encoder's segments pop and drift. It plays outright in a second player (see "Seamless switch"), unless the phone can't run one. The stream's own session is read every 2 s meanwhile, in its lowest quality, and playback returns once five of its own segments follow its ads, not only when they have left the playlist. |
| No live copy without ads (`RecordingStreams`) | On to the stream's own recording: the last 10 to 20 s of it are listed next, then what is added to it, until the break is over. The picture jumps back about 20 s once and to live again afterwards, instead of standing still. Playback speed stays at 1x meanwhile. A recording only subscribers may watch isn't used for others. |
| Nothing at all | The playlist ends before the ads and the stream waits. Every 3 s an empty segment (`#EXT-X-GAP`, 20 ms) is added, because Media3 gives up on a playlist that doesn't grow (`PlaylistStuckException` after 7 s). After the break it starts again at live, in the same session. |
| Ads aren't downloaded | Nothing of a blocked ad is requested, and nothing tells Twitch or an advertiser that one was shown. (Until December 2026 pre-roll segments were fetched and thrown away to move the session on; the copy makes that unnecessary.) |
| Notes | A break that plays through shows nothing; "Ad break skipped" is there with the controls. Only once the picture has stood still for 1.5 s does one line at its bottom edge say why, with the seconds left (`ui/player/AdNotes.kt`; also in the mini player, PiP and the multi-view tiles). |
| Sound across splices | `SyncedAudioSink` (in front of Media3's DefaultAudioSink, which only re-aligns jumps over 200 ms): overlaps dropped, gaps filled with silence, a 6 ms fade-in at the splice. |
| Frozen playback | Watchdog: position stuck 5 s while it should play → jump to live edge; again within 30 s → reload. |
| Latency during a break | Unchanged while the copy has the segments still being made. When it lacks them three playlists in a row, the latency target's floor is that of a stream without prefetch (3.5 s for 2 s segments) and the player eases out towards it. Stalls of a break waited out on purpose don't count against the connection, and arrival times aren't measured during a break (`LatencyGovernor`). |
| Latency after a break | `LiveRecovery` checks how far behind the target it is: a skip inside the buffer or a jump to the target instead of minutes of catching up. |
| Watch time | Not touched by any of this: `WatchReporter` counts the seconds in which the picture moves, whatever fills a break, and the stream's own playlist is read all through it. Breaks that used to stand still now count, too. |
| Expired tokens | A refresh, a 403 / 410 or a link past the token's `expires` gets a fresh usher URL (same login / proxy rules), and the ad blocker forgets a copy it had switched to. |
| Past broadcasts | With ads blocked and `/v1/vod/` playlists in the master, `VideoPlaybackResolver.withoutAds` lists the video's own files instead: they are in the folder of its preview pictures (`seekPreviewsURL`). Only after usher has let this viewer watch the video. Parts Twitch muted are named `-unmuted` there, which mostly answers 403: `MutedSoundDataSource` finds a file for them ([muted-videos.md](muted-videos.md)). A video saved for offline still gets the playlists Twitch sent. |

### Splicing (`AdSplicer`)
Until December 2026 each ad *slot* was filled with the copy's segment of the same time. Ads don't have the stream's
segment lengths (each ends with a short one), so moments were repeated or lost, and the times no longer matched after
the break. Now it goes by content:
1. Every segment has a moment: its live number, or its time where Twitch gives no numbers (then only for as long as the
   times agree).
2. After the last segment given comes the one with the next moment, from the stream itself or the copy.
3. A segment once given keeps its number and time for good, as HLS players need. After the break Twitch's own numbers are
   off by what the break changed, and its playlists are handed on with that difference.
4. A hole up to 4.5 s is played over. A larger one starts new numbers: Media3 then sees that it fell behind and starts
   again at live.
5. A second player reading the same playlist is given the same (the state is kept by URL), and a copy's times are
   brought onto the first copy's clock.

`FakeBroadcast` (core's test fixtures) is a pretend broadcast with ad breaks in the shape recorded from Twitch; `AdSplicerTest`
plays 100 random ones through and checks that no moment repeats, is missing or comes late.

### Checked with the real player (December 2026)
Media3's ExoPlayer on Robolectric, in real time, against that pretend broadcast with real MPEG-TS segments:

| Case | Result |
|---|---|
| Low latency, 28 s mid-roll, copy available | No buffering, no jump, still about 1.6 s behind live; one frame (33 ms) skipped at each splice. All 64 of 64 s count as watched. |
| Stream that starts with ads | Plays 0.7 s after the start, on the copy, and returns to the stream without buffering. |
| No copy, but a recording, 23 s break | No buffering; about 8 s after the break back at live with a 0.15 s stop. All 54 of 54 s count. |
| Neither | Stands still for the break (18 s), then back at live within 0.2 s. |

### Measured on Twitch (December 24 2026)
Signed out, from one data centre (Twitch answered from its US East servers), so with an account or elsewhere it may differ.

| Player asked as | Starts with ads (68 channels) | Got the ads of a break (20 breaks) |
|---|---|---|
| `embed` web, no device ID (the main stream) | 0 | 0 |
| `popout` web | 1 | 2 |
| `site` ps4 | 2 | 0 |
| `site` web, `frontpage` web | 3 each | 1 (`site`) |
| `site` android / ios | 17 / 17 | 16 (android) |
| `autoplay` android, `picture-by-picture` web (360p at most) | 18 each | 19 (`autoplay`) |
| `mobile_feed` android / ios | 16 / 18 | 20 (android) |

- The second column: seven sessions each of 35 channels, open at the same time for 9 minutes. The breaks include the ads some
  sessions got a few seconds after they were opened.
- 110 more channels were followed for 6.5 minutes as `embed` alone (12 hours of streams together): no ads at all.
- So visitors' copies are asked for as `popout` and `ps4` first; before, it was the two Android players.
- `mobile_feed`, which `vaft`'s testing version, TTV-AB and Xtra+ use, got the same ads as the other phone players and isn't
  used here.
- Real playlists of five channels, read every 2 s through their ads, went through `AdSplicer`: 16 sessions with ads, each with a
  clean copy, with low latency on and off. No ad segment came through, and nothing repeated or was missing.

## Compared with Xtra+'s Swap, Swap+ and VAFT
[Xtra+](https://github.com/razeNFR/XtraPlus) (AGPL-3.0; read, nothing copied) has three ways to get past a break:

| Xtra+ | What it is | Here |
|---|---|---|
| Swap / VAFT | The whole stream changes to a backup copy for the break | The seamless switch, for copies in another quality. A second player takes over in step, so it doesn't reload. |
| Swap+ | The copy's segments go into the stream's playlist; 1080p60 H.264 at most | `AdSplicer`, in every quality the copy has, 1440p too |
| VOD | Live plays through the stream's recording | `RecordingStreams`, once no live copy is clean |
| Public proxies as a last resort | Lists of other people's servers, built in | Not adopted: they see what is watched. An own proxy can be set. |

None of them brings back the sound of muted videos; that is a setting of its own there, and here: [muted-videos.md](muted-videos.md).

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
- **HEVC master-playlist rewrite**: a browser matter; ExoPlayer takes H.265 where the phone can play it.
- **Telling Twitch or advertisers that a blocked ad was watched** (impression, quartile or completion events): that would
  be a false report. A channel's ads count when they are shown: Support mode is there for that.
- **Blank MP4 for ad segment requests**, **`parent_domains` removal**, **ad click-tracking URL removal**: browser
  player details that don't apply here.

## Seamless switch (`StreamSwitcher`, `GaplessSwitch`, `SwappablePlayer`, `SeamlessSwitchOps`)
Splicing stays the first choice; the whole-stream switch is for copies that can't be spliced in, and the way back.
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
PDTs line up.

## Known limits
- Nothing here has played on a phone. Twitch was asked signed out only: what it does with an account is known from other
  projects' measurements.
- Which player types Twitch leaves ad-free changes. When every copy has the ads and the channel has no recording (or only
  for subscribers), the stream waits out the break.
- The recording can't go on in an H.265 stream sent as fMP4 (it is MPEG-TS), and what was said in the last 20 s before live is
  skipped when playback returns to live.
- Switching streams outright is seamless when the second player gets ready in time; otherwise it costs a short
  rebuffer (the picture holds its last frame meanwhile). Multi-view tiles have no second player: they splice another
  quality too.
