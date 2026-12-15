# Automatic integrity grab for playback (both token styles) and follow/unfollow/claim/redeem (withIntegrity)

## Decisions
- User's pick: auto-grab for actions and playback. One switch for both: `PlaybackPrefs.autoIntegrity` (pref key
  still `experimental_integrity`, default on): its own row at the top of Settings › Experimental (#82's page, merged
  into this branch), no longer under "Experimental stream token".
- `IntegrityGrab.enabled` carries the switch (IntegrityGrabber reads PlaybackSettings); `TokenStyle.Experimental`
  lost `autoIntegrity`. `grab(channel = null)` loads twitch.tv's front page (mutations only know channel IDs).
- Mutations (`withIntegrity` in gql/IntegrityToken.kt): the opt-in passive copy (IntegrityTokenStore) wins, else the
  grabber's cached signed-in token; on an integrity refusal one fresh signed-in grab and one retry. Shares the
  grabber's 2-min back-off with playback, so BonusClaimer's auto-claims can't loop grabs.

## Untested
- Nothing built here (no Android SDK, plugin repos unreachable). Run `./gradlew test :app:assembleDebug :app:lintDebug`.
- On the phone: does twitch.tv's front page send a gql request with `Client-Integrity` within 12 s (it plays a
  featured stream)? Does Twitch accept a grabbed token for followUser / claim / redeem? Debug log tag `integrity`.

## Open
- If the front page sends no token, pass the channel login to follow/claim/redeem and grab from the channel page.
