# Audit of login and tokens

Two passes over the session stores, the login screens, the web views, user scripts, the backup and the debug
report. Not built or run (no SDK here): every edit was checked by reading. Read in full in the second pass: every
file under `session/`, `ui/login/`, `ui/weblogin/`, `web/`, `websession/`, `backup/`, `debug/`, `ui/debug/`,
`IntegrityGrabber`, the five settings sections, `SignedInPage`, `Browser`, `WebViewCrash`, `WebViewLayout`,
`AppModule`, core `auth/*`, `Http`, `Catching`, `Json`, `SharedLookup`, `HelixClient`, `IntegrityToken`,
`TvGqlRouting`; and, without editing, the manifest, `res/xml/*`, `MainActivity`'s intent handling, `StreamSource`,
`AdFreeBenefits` and `ChannelPageScreen`'s web view. Not read: `StreakSaveService` (stopped at logout like the lurks).

## Fixed in the first pass
- `SettingsBackup.stage` / `BackupViewModel`: the picked file is unpacked into `files/restore_pending`; only the
  user's yes (`confirmRestore`) renames it to `files/restore`, which `UltravioletApp.onCreate` applies. Before, the
  file was unpacked straight into `files/restore`, so leaving the app on the question restored it. `stage` empties
  the folder when the zip can't be read to its end (test added).
- `LoginViewModel`: `Done` goes back to `Idle` when the session logs out (the view model outlives the login);
  `continueAsGuest` resets the state; the login result is logged in words.
- `DeviceCodeAuth.awaitApproval`: a 5xx or 429 on a poll is waited out like a lost connection (test added).
- `WebLoginStore.init`: `loaded` completes also when the store can't be read (`awaitLoaded` hung).
- `TvLoginStore.clear`: local state first, the revoke on the app scope; `keepFresh` revokes a refreshed token when
  the login was cleared while Twitch answered, instead of saving it.
- `LoginWebIdentity.setUp`, `IntegrityGrabber`: `allowFileAccess` and `allowContentAccess` off.
- `Redactor`: the rest of a `JSON input:` line is hidden (test added). `UserScripts`: no exception text in the log.

## Fixed in the second pass
- `SessionStore.refresh`: the exchange of the refresh token and the saving of the answer run in `NonCancellable`.
  The refresh token works once; a caller that was cancelled (a screen closing, a stopped job) after Twitch took
  it but before the new one was stored left a spent token behind, and the next refresh ended the login ("Refresh
  refused (400)" in the log, then the login screen). A failed write of the fresh tokens no longer throws into the
  caller either: they serve the run from memory.
- `SessionStore.init`: a session store that can't be read publishes "logged out" instead of leaving the app on
  `Loading` for good. The refresh and validation log lines carry the status or the exception's class, not its text.
- `TokenCipher.key` is `@Synchronized` (two callers that both found no key each made one; the second replaced the
  first's, and what the first encrypted was lost).
- `AccountCleanup.clearAccountData`: waits (up to 3 s) for the lurks it told to stop to end, and steps behind the
  last one on the main thread, before the streak records are wiped. `BackgroundLurk.stopAll` only sets a flag; the
  lane noticed it up to a second later and then wrote `addLurked` into the freshly wiped records, so the next
  account found that stream "already lurked".
- `UserScripts.install`: each rule's script is added by itself, in the rules' order. Joined into one script per
  set of origins, a syntax error in one (a list that isn't JavaScript) kept every other rule for those pages from
  running, although each is wrapped in `try`. `rebuild` runs one at a time (`rebuilding`), so a slow download
  that finishes late no longer puts the rules from before an edit back.
- `WebLoginStore`: the flow that empties the ad-free answers on an account change skips `Loading`, so "loading,
  then logged in" at every start is no longer taken for a change (a needless clear and a misleading log line).
- `DebugReport.build`: the crash file is read and the text redacted off the main thread.
- `IntegrityTokenStore.pageRequest`: the write stores what is copied when it runs. It was launched with the token
  of the moment, so one that ran after `forget()` or after the test was turned off put the token back in the store.
- `Browser.open`: only `http` and `https` go to the browser (links also come from Twitch's data: panels, a drop's
  account page).
- `LoginViewModel`: the "Login failed" line carries the status or the exception's class, not its text.
- `WebLoginScreen` (Settings › twitch.tv login): the web view's cookies and storage are wiped when the screen is
  left. Leaving while the cookie was being checked cancelled the save and the wipe after it, so the page's
  twitch.tv session cookie stayed in the web view's store until some other page wiped it.

## Needs a device test
- Log out while an auto-lurk plays: the start screen should give way to the login within about a second (the
  cleanup now waits for the lurk to end, 3 s at most). Then log in with another account that lists the same
  channel: the running stream is lurked again.
- Settings › twitch.tv login: sign in (kept, the screen closes as before); open it again and go back without
  signing in. On a phone whose WebView has no profiles, the Twitch presence page should come back signed in a
  moment after (it waits `HANDOVER_MS` for the other page's wipe, as after a channel page).
- Settings › Scripts with two or more rules for twitch.tv: all still run on the channel page, in the same order.
- Settings › Debug opens and shows the report; Share and Copy work.
- `AppModule.okHttp` (line 75) sets `User-Agent: Ultraviolet/<version> (Android)` on every request, replacing one
  the request brought. Two callers bring their own and never get it sent: `IntegrityToken.headers()` (the page's
  user agent, which the token may be tied to; `IntegrityToken.kt:32`) and `MinuteWatched` (a desktop browser's,
  for Twitch's page and the spade report). Not changed, because both paths work to some degree today and only a
  phone can say what Twitch does with the other user agent. The change would be: add `TvGqlInterceptor` before
  the user-agent interceptor and let its TV attempt `removeHeader("User-Agent")` (so that attempt keeps the app's),
  and in the user-agent interceptor keep a request's own header:
  `val r = chain.request(); chain.proceed(if (r.header("User-Agent") != null) r else r.newBuilder().header(...).build())`.
  Try with the integrity grab on: a follow from the app, and whether "Twitch refused" lines go away; and one watch
  streak lurk, whether its minutes still count.

## Needs a decision
- **"Continue without login" after an expired login** keeps the expired account's twitch.tv web login and TV
  login. The guest then isn't anonymous: streams are asked for as that account, minute-watched reports, the
  presence page, bonus and drop claims go on for it (everything that reads `WebLoginStore.token`). Forgetting them
  would be: in `AccountCleanup`, `suspend fun beforeGuest() { session.lastUserId() ?: return; webLogin.clear();
  tvLogin.clear(); withContext(Dispatchers.Main) { presence.signOut(); WebLoginCleanup.clearWebView() } }`, called
  in `LoginViewModel.continueAsGuest` before `session.continueAsGuest()`. The streak lists and records would stay
  for a later login with the same account (`last_user_id` is kept; another account still clears them). Not done:
  a subscriber who goes on as a guest loses ad-free streams until logging in again.
- **"Log in again" with another account** (the re-login screen while logged in) switches the account in place:
  `beforeLogin` clears the old account's data, but the session goes from one `LoggedIn` to the next, so `MainNav`
  and its view models stay. What was read once keeps the old account: an open chat's subscription
  (`ChatSource.kt:56`), `ModFeeds.run`, `ChannelModViewModel.start`, `MultiViewModel`. Either refuse another
  account there (compare `user.id` with `session.account` in `LoginViewModel.finishLogin`) or rebuild the
  navigation: `key(account?.userId) { MainNav(...) }` in `AppNav` (the activity-scoped `PlayerHostViewModel` and
  `ChannelScreenStores` would need the same reset).
- **A 401 from Helix that isn't about the token** ("Missing scope", "the ID in broadcaster_id must match the
  token's user", e.g. `/vip` on a login without `channel:manage:vips`) still costs a token refresh and a second
  request (`HelixClient.sendRaw`, line 170; `HelixSubscriptionsTest` expects it). Each refresh spends the single-use
  refresh token and rewrites the stored login. `SessionStore.refreshAfterRejection` could ask `/oauth2/validate`
  first and return null when Twitch still accepts the rejected token.
- **User script rules without a domain** (`##+js(...)`) run on every origin (`UserScripts.originRules`, tested so):
  in the checkout page that also means the payment provider's pages and captcha frames. Limiting them to
  twitch.tv would be safer; uBlock Origin's meaning is "everywhere".
- **Watch stats** (`WatchTime`) survive a logout and an account switch. They are the phone's (as saved channels
  are), so `WatchTime.clear()` is not called; say so if they should go with the account.
- `TvGqlInterceptor` uses the TV login whenever it belongs to the app's account, also when the twitch.tv web
  login is another account. Recorded as a product decision; unchanged.

## Outside this area (not edited; the change that would do it)
- `ui/chat/StreamRedeemStore.kt`: keyed by channel only, so one account's "limit used" marks apply to the next
  for up to two days. Add `fun clear() { cache.clear(); prefs.edit { clear() } }`; inject the store into
  `AccountCleanup` and call it in `clearAccountData`.
- `channels/NetworkContacts.kt` (Browse › Networking: who the user replied to, raids): another account sees them.
  Add `suspend fun clear() { context.networkStore.edit { it.remove(key) } }` and call it from `clearAccountData`.
- `channels/LiveSeen.kt`: the old account's follows keep being pre-cached for up to 7 days. Add
  `suspend fun clear() { context.liveSeenStore.edit { it.remove(key) } }`, called from `clearAccountData`.
- `whispers/Whispers.kt:381` (`load`): on an account change the old account's whisper notifications stay in the
  shade (with their text) and the window stays open; `whispers.json` stays until another account saves. At the
  top of `load`: `_conversations.value.forEach { NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG,
  it.userId.hashCode()) }; _ui.value = null`, and when `account == null`, delete the file on `Dispatchers.IO`.
- `mod/ModFeeds.kt:59`: feeds (mod log, AutoMod queue) stay in memory across an account switch and `run` keeps the
  account it started with. Follow `session.state`'s user ID and, on a change, cancel each feed's job, reset its
  state to `ChannelModFeed()` and start it again when `refs > 0`.
- `streaks/BackgroundLurk.kt:165`: a lurk whose stream is still being resolved when `stopAll` runs starts playing
  afterwards (as the logged-out account's web login resolved it). A counter raised by `stopAll` and compared before
  `play` would drop it.
- `ui/channelpage/ChannelPageScreen.kt:219`: `uri.host?.endsWith("twitch.tv")` also matches `nottwitch.tv`; use
  `LoginWebLinks.staysInside(uri.host)`. (The cookie's domain keeps it from such a host; the page would only stay
  in the web view.)
- `playback/AdFreeBenefits.kt:64`: a lookup under way when `clear()` runs stores the old account's answer
  afterwards (used for 30 minutes). A generation counter raised in `clear()` and compared before the `cache[key] =`.
- `ui/common/NetworkDiagnostics.kt:25` logs the exception with its text (`DebugLog.error(..., error)`).
- Manifest, `res/xml/*`, `MainActivity`: nothing to change. Exported are the activity (launcher, twitch.tv links),
  the media session service, the tile and the job service (both behind a system permission). The only deep link is
  `ChannelRoute(login)`; no link or extra reaches a signed-in page, a login or a setting. Backups and device
  transfer are off; one process, so one `SessionStore`.

## Left as is (small, or by design)
- `SessionStore.save` sets the tokens in memory before the write: a `signIn` or `signOut` whose write fails (disk
  full, Keystore) leaves memory and the published state apart until the next start. A refresh that fails over
  the network is tried again by every waiting caller in turn (each waits its own timeout). A renamed Twitch
  account keeps the stored name until the next login (`/oauth2/validate` would bring the new one).
- `AccountCleanup`: a step that throws (a store that can't be written) ends the cleanup there, before
  `session.signOut()`; the streak save service is stopped without waiting for it.
- `LoginPageLog` keeps host and path of the login pages and the text of the page's console errors (what tells a
  blank page apart); a channel page reached from inside the login web view would be named there.
- `DebugReport.copy` puts the whole report on the clipboard (a log full of long lines could pass Android's limit
  for one transaction); `share` leaves the redacted file in the cache until the next report.
- `SettingsBackup` carries `watch_streaks` and the other per-account lists without saying whose they were; a
  restore into another account brings them along. The manifest entry is read into memory whole.
- `WebLoginStore.save` (Settings › twitch.tv login) takes any account; a save still being checked with Twitch when
  a logout runs would be stored after it.
- `IntegrityGrabber` keeps a signed-in token in memory after a logout; it is only used while the same account is
  the web login. `IntegrityTokenStore.current()` logs on every call.
- `TvLoginStore.await`: tokens whose check fails with a network error are neither kept nor revoked.
- Hard-coded English in `LoginViewModel` ("Login was declined on Twitch."), `WebLoginStore.save`, `TvLoginStore`
  and `DebugReport.share`'s chooser title.
