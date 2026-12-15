# Experimental stream token: automatic integrity grab (IntegrityGrabber, TokenStyle.Experimental.autoIntegrity)

## Decisions
- User's pick: grab the `Client-Integrity` token (Xtra's way), not the twitch.tv `auth-token`.
- Only for the playback token in Experimental mode (switch under it, on by default). Core gets an `IntegrityGrab`
  hook; `PlaybackResolver.ask` sends a cached token at once and, on an integrity refusal (login or anonymous),
  grabs once more and retries once. The token's Client-ID, X-Device-Id and User-Agent go with it.
- Hidden WebView in its own profile `uv_twitch_integrity` (never the shared cookie store: it would clash with the
  login/channel pages); no profiles → no grab. Loads `twitch.tv/<channel>` (its player asks gql for a token),
  copies the first gql request carrying the header, 12 s timeout, profile wiped after every grab (crash sweep covers
  it via the profile marker). Signed-in grab puts the web login into that profile only for the grab.
- Tokens in memory only, until expiry; a signed-in one only for the same web account. A failed grab waits 2 min.
- Separate from the opt-in "Integrity token" test (IntegrityTokenStore), which stays for follow/claim/redeem.

## Seen on the phone (user, 2026-11-29)
- With the opt-in "Integrity token" setting on (IntegrityTokenStore's copied token), Twitch accepts the app's
  follows/unfollows etc. (the GQL mutations): the setting is what made them work.
- Watch streaks still need Twitch presence (the hidden twitch.tv companion): watching in the native player alone
  doesn't count.

## Untested
- Nothing ran here (no Android SDK). Run `./gradlew :core:twitch:test :app:assembleDebug :app:lintDebug`.
- On the phone (Vanadium): does a never-attached WebView run Twitch's page and its integrity script (timers may be
  throttled)? Does Twitch accept a token made in the `; wv` WebView for the playback token? Look for `integrity`
  lines in the debug log ("Grabbed an integrity token in N ms" / "No integrity token came").

## Open
- Possible next step: feed the automatically grabbed token to follow/claim/redeem too (today only the opt-in
  test's copied token goes there), so no signed-in page has to be open first.
- If unattached views don't run the page, attach it offscreen like the presence companion does.
