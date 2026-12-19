# Security and crash check (Dec 19 2026)

## Fixed in this change

- **Crash: GQL mutations on a network error.** `ViewerGql` claim / redeem / power-up / share / identity caught only
  `TwitchApiException`; an `IOException` (no network, `DataSaverBlocked`) or a non-JSON answer escaped. The bonus
  auto-claim runs inside `ChannelChatViewModel`'s points collector and `redeem()` had no guard, so either closed the
  app. They now return `Failed(<exception name>)`.
- **Crash: anything uncaught in `@AppScope`.** The scope had no `CoroutineExceptionHandler`, so one failing job
  (a socket loop, a parser) killed the process. Exceptions now go to the debug log; `Error`s still crash.
- **Security: backups carried user scripts.** `user_scripts` (rules + resource list URLs) was exported and restored.
  Those scripts run in the signed-in twitch.tv WebViews, so a shared backup could install a script list that reads
  the web login. Now in `SettingsBackup.NEVER`.
- **Redactor:** GitHub tokens, JWTs and `v4.public.` integrity tokens are hidden in debug reports.

## Checked, no change needed

- Manifest: only MainActivity, PlaybackService (media session), the QS tile and the job service are exported;
  receivers/providers are not. PendingIntents are immutable. No `registerReceiver` calls.
- Network security config: Twitch domains HTTPS-only; cleartext only for the OBS client; system CAs only.
- WebViews: no JS interfaces, no file access; navigation outside twitch.tv goes to the browser, other schemes dropped.
- In-app updates: SHA-256 from GitHub checked, Android checks the signing key; the token isn't sent to the file host.
- Backup restore: entry names checked against `[a-z0-9_]`, size-capped; secrets (session, web login, tokens) excluded;
  proxy/OBS passwords are encrypted with a device key.
- Untrusted parsing (IRC, EventSub, Hermes, 7TV, BTTV, whispers) is wrapped or null-safe.
- Foreground service starts are wrapped for `ForegroundServiceStartNotAllowedException`.

## Left as is (low risk)

- The exported MainActivity reads extras from any app; a crafted bundle could crash it at worst (local only).
- The media session accepts every controller (needed for Bluetooth, Android Auto, the system media panel).
- `viewModelScope` has no global handler; a scan of launches calling Helix/GQL without a guard found only the redeem
  call fixed above, but calls through other wrappers weren't traced one by one.
