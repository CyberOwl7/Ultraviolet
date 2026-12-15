# "Experimental stream token" (Xtra's way, PlaybackResolver TokenStyle.Experimental, Settings › Playback); codec-aware qualities

## Decisions
- User renamed the mode from "Xtra" to "Experimental". Ported from Xtra (Zxtra7 `PlayerRepository.loadStreamPlaylistUrl` / `loadStreamPlaybackAccessToken`): same GQL
  query and hash as ours, so the switch changes only what differs: main-stream playerType "site" (not "popout"),
  usher `/api/v2/channel/hls/` without `player_backend` / `playlist_include_framerate`, `platform=web` when av1 is
  asked for, and an `isForbidden` token for the login is asked for again anonymously (refusal `Other`).
- Backup copies (BackupStreams) keep their own players; only a `live()` call without a player gets "site".
- H.265 is global (user's call: a regular Twitch feature): `DEFAULT_CODECS = h265,h264` for every style.
  AV1 is an Experimental-only toggle, off by default (Twitch doesn't serve it now).
- Token proxy (Xtra's "proxy the playback access token"): HTTP proxy for the GQL token request only, Basic login
  via `proxyAuthenticator`, password encrypted with `TokenCipher`. The twitch.tv login is never sent through it
  (as in Xtra): `LoginRefusal.TokenProxy`. A failing proxy is `PlaybackException.ProxyFailed`, no silent fallback.
- Codecs: `Variant.codecs` / `videoCodec` from CODECS; `sameRendition` and `closest` keep to one codec (an unnamed
  codec matches any, so playlists without CODECS behave as before); lurk's lowest quality prefers H.264; the player
  menu (already only decodable tracks) adds " · H.265" when a name repeats.

## Untested
- Nothing ran: Gradle plugin resolution fails here (Maven Central). Run
  `./gradlew :core:twitch:test :app:assembleDebug :app:lintDebug`, then on a phone: does "site" or v2 change ads,
  does a forbidden-login stream now play anonymously, does the token proxy work (and an ad-free country help), menu labels on an H.265 channel.

## Open
- Unknown whether Twitch lists one quality name in both codecs at all; check a channel with Enhanced Broadcasting.
