# Branch claude/upbeat-einstein-8un5cp: ad-break PlaylistTail, /simplify pass, watch streak kept, Slimstream themes

## Ad-break player error (PlaylistTail)
- `IndexOutOfBoundsException` on retries after an ad break: Media3's HlsChunkSource only handles "next == size";
  our rewritten playlist ended two segments early. `PlaylistTail.hold` (last step of `rewritePlaylist`, multi-view
  too) re-lists the last 32 handed-out segments after the new end, toggling DISCONTINUITY when the source changed.
- Check: the debug log line "Playlist ended at segment …" after a break; the same error without it means another cause.

## /simplify pass
- `gqlRequest`/`postGql`, `TextSocket.end`, `Reconnector` + `LiveConnection` (one backoff for Hermes, EventSub,
  7TV, BTTV, IRC, OBS; BTTV now reconnects on network return), `catching {}` (~55 sites; `runCatching` left alone:
  it swallows cancellation), `ChannelDirectory` + `SharedLookup`, IRC read only for chatter flags when logged in.
- Not done: `SubscriptionLookups` login cache, `ClipPreviews.duration` m:ss. `ObsClientTest` password test can
  time out under full-suite load (passes alone).

## Watch streak kept (StreakEarned)
- Signal: Hermes `points-earned` with `reason_code` `WATCH_STREAK` (web login needed). Listens only while
  `NowPlaying` or multi-view (`MultiStreams.playing`) plays. No streak length in it: the count still comes only
  from a shared milestone; "kept" shows for 12 h. Chat card is local and not replayed; notification opt-in.
- Rejected: guessing the length from the bonus amount. Open: sharing the streak from the app (mutation unknown).

## Themes (Settings › Appearance)
- Slimstream's `themes.css` values in `ui/theme/Palettes.kt`; other roles derived, secondary/tertiary pulled to
  4.5:1. Gray gets neutral surfaces. Defaults keep the old look (system mode, wallpaper colours, black dark).
- Not taken: matching app icons, "new season" prompt. Seasonal changes on the next start, not while open.

## Untested on a phone
- Chat after network loss/return, first-time chatter flags, ad breaks with PlaylistTail, whether app playback
  earns the streak bonus, every theme and the system bar icons.
