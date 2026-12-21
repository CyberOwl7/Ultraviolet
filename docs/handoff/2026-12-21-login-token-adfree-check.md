# Login, integrity token and ad-free check (2026-12-21)

Code read of login (device code + single web login), integrity tokens, ad blocking and Turbo/sub ad-free playback,
and the watch streak UI. Checked in code only, not on a device.

## Fixed in this branch
- **Account switch after an expired login.** `SessionStore.expire()` logs out without `AccountCleanup`, so the old
  account's twitch.tv web login, streak records, follows, lurks and mod cache stayed. A new account approved in the
  browser (no cookie) then ran Bits, follows, points and ad-free playback with the old account's web login.
  `SessionStore` now keeps `last_user_id` (removed only by a real logout, back-filled at start for older installs);
  `LoginViewModel` calls `AccountCleanup.beforeLogin(newUserId)` before keeping the new web login, which clears
  the previous account's data when the IDs differ (go-live checks stay on).
- `SessionStore.validateEveryHour` guard is an `AtomicBoolean` (start-up and signIn run on different threads of
  the multi-thread `@AppScope`, so two hourly loops could start).

## Looked at, fine
- Device-code flow: pending code encrypted, resumes after the phone kills the app, `slow_down` honoured, refresh
  under a mutex with stale-token check, 400/401 refresh → expired notice; offline keeps the login.
- `WebLoginStore.save(expectedUserId)` refuses a cookie of another account; tokens encrypted with a Keystore key.
- `PlaybackResolver`: the web login goes with the PlaybackAccessToken request whatever Block ads says; integrity
  refusal → one retry with a grabbed token (if on) → anonymous with a chat note. Integrity tokens are sent with
  their own client ID / device ID / UA. Grabbed tokens live in memory only and are tied to the web login's account.
- `AdFreeDecision`: token or subscription/Turbo answer decides; the ad filter still runs on ad-free streams and
  `process()` still looks for a backup if an ad shows up anyway.

## Leftovers (not changed)
- `StreamSource.refusalNote(Expired)` still says "Log in again under Settings › twitch.tv login"; since the single
  login, logging in again in the app renews it too. Could offer a one-tap "Log in again" instead.
- `BackupStreams` caches per (channel, player), not per web account; harmless now that a switch clears things,
  but a cache keyed by account would be cleaner.
- `IntegrityTokenStore.current()` logs on every call (log noise while the test is on).
- `AdFreeBenefits.lookup` isn't de-duplicated: two screens starting the same channel at once ask twice.
- **Streak "kept" in the points bar is a 12-hour window** (`KnownStreak.keptRecently`): a second stream the same
  day shows "kept" from the first stream's bonus while it is really at risk. The Following page uses
  `StreakStatus.of` with the session start and gets this right. See the UI ideas below.

## Watch streak UI ideas (for the bar under the player)
1. **One status chip from `StreakStatus`** instead of count/"kept": 🔥12 · Kept (green, Twitch confirmed),
   Not confirmed yet (amber), At risk (red), Missed · save by 21:40 (red, with Save), Saving… (amber). Same
   colours and wording as Following, so the two never disagree; fixes the 12-hour "kept" above.
2. **Tap the chip → small streak sheet**: count, this stream's state with the reason ("bonus received 14:02",
   "watched 7 min here, waiting for Twitch"), minutes watched this stream, list/lurk toggles with labels, Share.
3. **Progress while at risk**: a thin ring/bar on the chip for minutes watched this stream, turning green on the
   bonus; "watch a bit more" text only when Twitch is late.
4. **Kept moment**: when the bonus arrives, a short animated flame + snackbar "Streak kept · 13 streams · +450"
   with Share, instead of only a chat card. Respect reduced-motion.
5. **Share prompt in the right place**: when Twitch offers a share, put Share on the chip (pulsing dot) rather than a
   separate text-button line; remember "not now" per stream.
6. **Player overlay badge** (optional, landscape/fullscreen where the bar is hidden): small flame with the status
   colour in the player's top corner for a few seconds when the state changes.
7. **Notifications**: group per channel; at-risk notification shows time live and "Lurk" + "Open"; kept notification
   gets a "Share" action that opens the share dialog; missed notification carries the deadline as a chronometer.
8. **Accessibility**: status in the content description ("Watch streak 12, at risk"), not colour alone.
