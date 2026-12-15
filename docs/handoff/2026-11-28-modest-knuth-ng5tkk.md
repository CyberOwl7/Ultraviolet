# Integrity token, split cards, minimize, notification Lurk, power-ups, Mute, scripts, streak re-check; data saver, PiP & background, font/size

## Decisions
- Integrity token (off by default): passive copy of `Client-Integrity`/`Client-Id`/`X-Device-Id` from the signed-in
  page's gql requests, sent only with follow/unfollow/claim/redeem, encrypted per web login, forgotten on web logout.
  Rejected: re-sending the page's `/integrity` POST through OkHttp (CORS/preflight risk, breaks the page).
- Channel open/close: `ChannelSplit.active` + `Modifier.splitCard` (player from the top, chat from the bottom), driven
  by `CardFrame`'s `shown`; other screens are `cardScreen<T>` cards (corners, shadow, scrim; predictive back seeks them).
- Minimize pops first, then shrinks (`MinimizeState.collapse`); the mini player waits for `MiniDock.handoffReady`.
  `Backdrop` (owners stacked via `want`) draws the last ordinary screen only while dragging. Rejected: shrinking first
  over the Backdrop recording (blank when it is lost, e.g. after PiP/background).
- Notification picture: `SwappablePlayer.metadataOverride`. Rejected: replaceMediaItem (resets stats, proxy follow).
- Power-ups: Bits ones pay out as 0-point automatic rewards; `parseChannelPoints` moves them out of the rewards (GQL
  field names guessed); `LiveEvent.Redeemed.powerUp` keeps them out of chat redemption lines.
- Mute (`MutedChannels`): filtered at each view model's state (search/direct opening still work); workers skip them.
- Watch streaks off: only when `earning.watchStreakPoints` has readable `points`, all 0 (else unknown).
- Streak re-check (`WatchStreaks.reminderFor`): proof is the RewardList count rising during the stream (or a bonus,
  milestones only); a rise whose lower count was last read before the stream re-checks too. Restarts < 30 min after
  the worker last saw the stream live join it (`StreakSession`). Rejected: the bonus alone (milestones only).
- Scripts (`UserScripts`, `Scriptlets`): DOCUMENT_START_SCRIPT per origin set, never on login pages; rules with only
  `~` exclusions are skipped. Bonus: `claimNow` presses on a hidden attached WebView, the page only as fallback.
- `DataSaver`: Cut = OkHttp interceptor (not WebViews); streams `player.stop()` + `ConnectionStatus.DataSaver`. Away:
  `AwayBehaviour` (ON_STOP+700 ms; PiP exit <2 s before = window closed), `PipController.autoEnter`, `lurkSound/lurkAuto`.

## Untested
- Unit-tested here only; nothing on a phone (split timing, drag-release minimize, media button slots, preview
  `?renewal=`, integrity header accepted, FrameDrops thresholds, presence alpha 0.02 + offscreen).
- Streak re-check assumes Twitch raises the count mid-stream; if only at its end: a false re-check each stream.
- Data saver/away/PiP: deciders unit-tested only; ON_STOP vs PiP-close order, screen-off, new multi-view tiles unverified.

## Open
- Integrity: no "get a token now" button; if Twitch binds the token to Kasada/session cookies, drop the test.
