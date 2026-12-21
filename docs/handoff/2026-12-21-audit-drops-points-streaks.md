# Audit: drops, channel points and watch streaks

Read through the streak pipeline (worker, lurk, save, bonus listener), minute-watched reports, Hermes, drops,
channel points, bits and the watch stats; fixed what was clearly wrong and small, listed the rest. Not built or run
(no SDK here): every edit was checked by reading.

## Fixed here
- `StreakEarned`: also listens while `WatchReporter.watching` (any registered player). A background lurk goes
  through neither `NowPlaying` nor the multi-view, so its `WATCH_STREAK` bonus was never heard: no `recordKept`, the
  stream stayed Unconfirmed and was re-checked, and the "kept" notification never came for lurks.
- `StreakSaveService` marks the stream `save_failed_` when its save starts; `WatchStreaks.vodWatched` takes the mark
  off once it played through; `StreakWorker.missed` skips the channel whose save is playing
  (`StreakSaver.savingChannel`). Before, a save that died with the process left `missed_` set ("handled") and
  nothing else: never retried, never told.
- `BackgroundLurk.run`: ends on `Player.STATE_ENDED` (`End.StreamOver`) and pauses that stream ID like a failed one
  (Helix can list it as live a little longer). Before, the lane, the service and the notification were held until
  the lurk's time was up (22 min for a streak, up to 60 for the others).
- `WatchReporter.count`: waits for a registered watch instead of ticking every second (with a main-thread hop) while
  nothing plays; `account` is `@Volatile`. Its log lines no longer carry the account's or the channel's login.
- `WatchStreaks.readAfterStream`: logs the channel's ID, not its login (`label` stays in the signature for the
  callers).
- `DropsGql.parseInventory` / `parseDashboard`: one entry per campaign, drop and earned reward ID (the Drops window
  keys its rows by them); the "ready" rows are keyed by campaign and drop. Test in `DropsTest`.
- `BonusClaimer.claim`: the profile wipe is in a `finally` around the whole sign-in and page, not only the page.

## Left as is (needs a device, a decision, or is someone else's file)
- A stream that starts and ends between two checks is only found from its past broadcast (`StreakWorker.unseen`):
  a channel that keeps no past broadcasts is never caught that way. In Doze the 15-minute check can be hours apart.
- `StreakWorker`: every offline listed channel costs one Helix `getVideos` per check (plus one or two GQL reads while
  its stream reads as missed). Could be limited to channels seen live since the last answer.
- Auto-save without the battery exemption (or on low battery, battery saver, metered data): `StreakSaver.tryStart`
  is refused on every check and the user is only told 3 hours before the window closes
  (`TELL_BEFORE_DEADLINE_MS`); if those hours fall into quiet hours, never.
- `StreakWorker.lurkStep` marks a stream as reminded when its lurk starts. If the lurk then fails or is stopped and
  auto-lurk is blocked later, no reminder comes for that stream.
- The lurk notification's Stop marks the lurked streams as "not again" (`setLurkStopped`), streak ones included.
- `BackgroundLurk.run` stops `LurkService` when the last lane ends; a lane ending within the first second after
  `startForegroundService` could stop it before it called `startForeground` (narrow; not seen).
- The lurk loop counts with `delay` (uptime): with the player ended or idle there is no wake lock, so in deep sleep
  the loop pauses until the next wake.
- `points-spent` (viewer's points topic) is ignored: with the topic live the balance isn't polled, so points spent
  elsewhere (another device, a prediction) show only with the next `points-earned`. Payload not captured with a real
  account, so not parsed here.
- `HermesClient`: a welcome followed by a close reconnects about once a second (the backoff resets on welcome), and
  `Outcome.Reconnect` has no backoff. A cancelled connection loop can set `session` after `unregister` cleared it;
  harmless as far as read (that session is never ready, the next connection replaces it).
- `Drops`: an auto-claim that fails once is not tried again until the account changes (`tried`); a failed claim by
  hand shows nothing; when the web login's user ID can't be read, the drop events topic isn't retried until the
  login or the playing state changes. `DropFarm.bad` is in memory only.
- `Drops.claim` logs Twitch's refusal text and `MinuteWatched` failure reasons carry exception messages (hosts; IPs
  are redacted). Kept: they are what tells a retired query or a DNS blocker apart.
- `WatchTime` rewrites its whole file (up to 800 days) once a minute while something plays.
- `StreamRedeemStore` (per channel, not per account), `WatchTime` and `LiveSeen` survive a logout; the redeem holds
  ("limit used") of one account then apply to the next for up to two days. Needs a `clear()` called from
  `AccountCleanup`.
- `ShareStreakDialog`: a rotation while the share is sent cancels its scope; the share may still have gone through.
- `ChannelChatViewModel` (not this area's file): `pointsProblem` is never cleared after a later success; the bonus
  can be claimed twice at once (points event plus a refresh), the second answer then shows "claim failed"; the
  stream is recorded as watched by one Helix read ten minutes in (a failed read is never repeated, a new stream ID in
  the same visit is never recorded); one log line names the channel.
- `ChannelChatUi` points row returns early (nothing shown, list toggles included) when there is no balance, no
  streak and the channel isn't listed, e.g. without the twitch.tv login.
- `ChannelLiveViewModel`, `LiveBannersViewModel`, `ChannelChatViewModel`: when the channel lookup fails once at
  opening (offline), nothing is retried for the screen's life.
