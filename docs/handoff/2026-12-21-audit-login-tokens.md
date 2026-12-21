# Audit of login and tokens

Two passes over the session stores, the login screens, the web views, the backup and the debug report. Not built
or run (no SDK here): every edit was checked by reading. The second pass is still being written up below.

## Fixed here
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

## Left as is (uncertain, or needs a decision)
- `TvGqlInterceptor` uses the TV login whenever it belongs to the app's account. The twitch.tv web login can be
  another account (Settings › twitch.tv login takes any); a follow, claim or cheer then goes out as the app's
  account, not the web login's. Recorded as a product decision.
