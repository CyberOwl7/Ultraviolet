# Report minutes watched (WatchReporter, MinuteWatched); Settings › Experimental page

## Decisions
- User asked for an opt-in to make watch streaks count without Twitch presence. The integrity token is GQL-only;
  watch time is (as far as known) credited from the web player's spade `minute-watched` events, so that is what
  `MinuteWatched` sends: Base64 JSON `[{"event":"minute-watched","properties":{channel_id, broadcast_id,
  player:"site", user_id, live, channel, game, game_id}}]` as form field `data`, desktop Chrome UA, the way
  channel-points farmers do. Spade URL read from the channel page or its `config/settings.*.js`, kept per run,
  looked up again after a refusal or network error.
- `WatchReporter` (app-level, created in UltravioletApp): main player only (NowPlaying), needs the web login
  (user ID from oauth2/validate, once per account), reports after every 60 s in which `LiveStats.playing` was true;
  stream ID/category from ChannelDirectory, re-read every 5 min. Log tag `streaks` (first report, then every 10th).
- Settings › Experimental (`SettingsPage.Experimental`, ExperimentalSection.kt): Experimental stream token (+AV1,
  auto integrity grab, token proxy) moved from Playback; Integrity token test moved from the main list (still only
  with the web login); the new switch. Search index moved with them.

## Untested
- Nothing ran on a device; `./gradlew :app:assembleDebug :app:lintDebug` not run here (no Android SDK).
  `:core:twitch` tests pass (MinuteWatchedTest).
- On the phone: does spade answer 204 ("Minute watched reported … HTTP 204")? Does a streak count with presence
  off after watching a full stream (the 30-minute re-check reads the count)? Do points accrue too?

## Open
- If streaks don't count: the farmers also fetch the stream's playlist/segments with a token for the account; the
  native player does that only when the twitch.tv login is used for playback (not via proxy/backup copies).
- Multi-view tiles and BackgroundLurk without the main player send no reports.
- IntegrityGrabber's WebView is never attached; PresenceController says Android throttles unseen web views, so the
  automatic grab may need an offscreen host like PresenceLayer.
