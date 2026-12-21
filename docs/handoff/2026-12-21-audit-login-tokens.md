# Audit of login and tokens

A first pass over the session stores, the login screens, the web views and the backup; it was cut short, so what is
listed is what was found up to then, not a statement that the rest is clean.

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

## Left as is (uncertain, or needs a decision)
- `TvGqlInterceptor` uses the TV login whenever it belongs to the app's account. The twitch.tv web login can be
  another account (Settings › twitch.tv login takes any); a follow, claim or cheer then goes out as the app's
  account, not the web login's. Whether to require all three to be one account is a product decision.
- Not reached: `SessionStore` refresh under concurrent 401s, `IntegrityTokenStore`, `WebSessionPages`,
  `Scriptlets`, `Browser.kt`, `HelixClient`, the manifest's exported components and deep links.
