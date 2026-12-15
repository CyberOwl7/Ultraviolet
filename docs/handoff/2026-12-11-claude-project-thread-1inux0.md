# 2026-12-11 claude/project-thread-1inux0

Rewards that can't be redeemed are marked before a tap; the chat keeps its newest lines in sight while typing.

## Rewards (`ui/chat/RewardAvailability.kt`, `RewardsSheet.kt`, `ChannelChatViewModel`)
- `rewardBlock()` is the one place that decides a reward's state (paused, sold out, own limit, resting, points, live
  only, probably live only). Only `ProbablyLiveOnly` stays tappable (`soft`); the rest are greyed out (alpha 0.5,
  reason in error colour).
- Twitch's `ChannelPointsContext` has isPaused/isInStock/cooldownExpiresAt but nothing for the viewer's own
  `maxPerUserPerStream` count. `StreamRedeems` fills that in: own successful redemptions per stream (count + exact rest
  `now + cooldownSeconds` at once), and refusals (`refused()`: own limit / sold out for the stream; cooldown /
  disabled as guesses, `exact = false`). Guesses ≥ 15 s old give way to each fresh list (`settled()`); Twitch's
  `cooldownEndsAtMs` always wins over a guess.
- Per stream: `inStream(streamId)` resets when the Helix stream id changes (read in `openRewards`). Kept per channel
  in the process-wide `StreamRedeemMemory` (lost when the app process dies; redemptions made on another device are
  only learned from Twitch's refusal).
- The open sheet re-reads the list every `REWARDS_REFRESH_MS` (20 s) and stops on close.

## Chat while typing (`ChannelScreen`, `ChatList`, `ChatInput`)
- `typing = WindowInsets.isImeVisible && inputBounds.focused` (`ChatInputBounds.focused` is now Compose state).
  While typing, stream info (top), banners and the pinned message get `Modifier.foldedAway` (measured, height 0, not
  placed: they stay composed so polls/timers don't restart). Video untouched in every layout.
- `ChatList`: re-follows the newest line when its viewport height changes (keyboard, banners), and `toNewest` scrolls
  to the bottom of a line taller than the list. Its own jumps set `jumping` so they don't count as the reader
  scrolling away.

## Untested
- Not compiled here (no Android SDK). `RewardAvailabilityTest` passed with kotlinc + JUnit against a stub of
  `ChannelPoints.Reward`. Run `./gradlew test :app:assembleDebug :app:lintDebug` first.
- On a device: keyboard open/close with the chat following, the fold in landscape and lurk layouts, refusal codes
  Twitch really sends for the per-viewer limit.

## Follow-up (same day, second PR)
- **Why the keyboard fix didn't hold:** `LazyListState.scrollToItem` runs under a `MutatorMutex`, which cancels the
  *caller's Job* when another scroll (next message's jump, a finger) takes over. The viewport watcher called it from
  its `LaunchedEffect`, so the first interruption killed the watcher for good. Now every jump runs in its own job
  (`jumpToNewest`, latest wins, `jumping` cleared only by the latest), and a second watcher jumps whenever
  `canScrollForward` while following and idle.
- **Live reward state:** `LiveEventParser.rewardState()` reads a PubSub reward object (`custom-reward-updated`'s
  `updated_reward`, a redemption's `reward`; `redemptions_redeemed_current_stream ≥ max_per_stream` → out of stock).
  `LiveChannelEvents.rewardChanges(channelId)` is collected while the sheet is open; `applyRewardState()` merges it
  into `ChannelPoints` (a redemption rests the reward from `redeemed_at` + cooldown, since Twitch sends the
  pre-redemption `cooldown_expires_at`).
- **Own redemptions anywhere:** the user points topic's `reward-redeemed` is now parsed; `StreamRedeems.told()`
  counts them by redemption ID, `count()` = max(app count, told IDs).
- **Kept on the phone:** `StreamRedeemStore` (SharedPreferences "stream_redeems", JSON, 2 days, 100 channels)
  replaces the in-memory map. Confirmed offline → the channel's entry is cleared (ended stream's limits are gone).
- Untested on a device: whether `custom-reward-updated` really arrives for viewers on the channel topic (Hermes),
  and the user topic's `reward-redeemed` shape (from twitch4j, not captured).

## Follow-up 2: cooldown shown as "sold out"
- Twitch's `ChannelPointsContext` reports a resting reward as `isInStock: false` (seen by Yae with a 10 s cooldown:
  countdown for ~2 s, i.e. until `REFRESH_AFTER_REDEEM_MS`, then "Sold out"). `rewardBlock()` checked stock before
  rests. Now a known rest wins; "sold out" only when `Reward.limitUsed` (new `redeemedThisStream` from
  `redemptionsRedeemedCurrentStream` ≥ `maxPerStream`), a SoldOut hold, or not in stock with no other explanation.
  Not in stock + cooldown + no limit per stream = resting (end unknown → "Resting, back shortly").
- `keepKnownRests()` (on every `refreshPoints`): a future `cooldownEndsAtMs` known before (live redemption event)
  survives a fresh list that has none.
