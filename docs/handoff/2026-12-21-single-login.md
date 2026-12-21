# Single login (2026-12-21)

One in-app login now gives both tokens: the device-code token (Helix, EventSub) and the twitch.tv `auth-token`
web login (GQL: ad-free playback, Bits, subs checkout, follows, points, drops, presence, whispers).

## What changed
- `LoginViewModel`: the opt-in checkbox is gone. After approval the WebView's `auth-token` is always read (if the
  WebView works; the cookies were wiped when the login started, so a cookie found belongs to this login, even when
  the user switched to the browser after signing in) and saved with `WebLoginStore.save(token, expectedUserId)`,
  which refuses a token whose `/oauth2/validate` user ID differs from the device-code account.
- Re-login (missing scopes) goes through the same flow, so it also renews an expired web login.
- Browser approvals can't bring the web login; the start screen says so, and Settings › twitch.tv login stays as
  the one extra sign-in for them (and for installs that logged in before this change).

## Ad-free without the ad blocker
Checked in code, not on a device: `StreamSource.resolve` and `PlaybackResolver` send the web login with the
`PlaybackAccessToken` request whatever *Block ads* says (only the experimental token proxy leaves it out), and the
authenticated stream is played even when the ad-free answer is unknown (no proxy set). So subs/Turbo get Twitch's
ad-free stream with ad blocking off. Remaining risk: Twitch refusing the login with an integrity error
(`LoginRefusal.Integrity`) → anonymous stream with ads and a chat note.

## Not done / ideas
- A token from Twitch's first-party Android TV client (`ue6666qo983tsx6so1t0vnawi233wa`, device-code flow) is
  what Xtra uses for GQL mutations without integrity checks. Chaining that second device code in the same WebView
  (one extra Authorize tap, no second sign-in) could make follows, claims and cheers work without Twitch's page.
  Needs every GQL client to take the token's client ID with the token. Unverified.

## Untested on a device
- Cookie capture right after approval on the user's phone; the account check; the new login screen text.
