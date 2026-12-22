# One login sets up everything (2026-12-22)

- `LoginViewModel.finishSetup`: after the device-code login is approved and **kept**, the web view opens Twitch's
  activation page once more, for the Android TV client. In-app logins: one Authorize tap. Browser logins: sign in
  there first, and the `auth-token` cookie becomes the web login. `LoginSetup` decides what is missing.
- `SessionStore.finishingLogin` keeps the login screen up meanwhile (first login only; "log in again" is a screen of
  its own). In memory: an app closed during the step starts logged in, with the rest left to Settings.
- `SessionStore.refreshAfterRejection` asks `/oauth2/validate` before spending the single-use refresh token (was an open
  decision in the login audit).

## What can't be folded into one sign-in
- Browser logins: the app can't read the browser's cookies, so twitch.tv needs a second sign-in inside the app. Accounts
  that only sign in with Google or Apple need a Twitch password for it (those pages refuse web views).
- The TV login is another Twitch client, and Twitch wants its own Authorize for it.
- Twitch ends logins itself: 30 days unused, password changed, app disconnected.

## Untested on a device
- That the activation page takes the second code without asking to sign in again.
- That Twitch accepts the TV login for the mutations (`TvGqlRouting`; it falls back to the usual way).
