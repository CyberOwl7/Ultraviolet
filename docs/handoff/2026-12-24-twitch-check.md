# Twitch check page (2026-12-24)

Settings › Twitch check: one tap tries everything the app needs from Twitch and shows what works, without changing the account.

## What and where

- `core/twitch/.../check/SafeRequests.kt`: `readOnly()` is a client that lets GETs and the website API's queries out and
  keeps every change on the phone (`NotSentException`). `DryRun` sends a change so that Twitch checks it but can't run it:
  the mutation gets `@include(if: $uvDryRun)` and that Boolean is sent as an empty list, declared last. Twitch names
  unknown fields and inputs first and stops at the bad variable when the rest is right. Stored (persisted) mutations are
  sent without their input. Tried on gql.twitch.tv signed out on Dec 24 2026. `@skip(if: true)` is no use: Twitch then
  skips the check too.
- `AccountChange.kt`: every mutation of the app, each with IDs that don't exist. `IntegrityProbe.kt`: page 2 of the live
  streams is a read that Twitch guards with its integrity check. `Trouble.kt`: what kind of failure an error is.
- `app/.../check/`: `CheckItem` (the rows), `TwitchRequests` (what each one asks), `TwitchCheck` (runs them, four at once,
  25 to 45 seconds each at most, keeps the results while the app runs). Page: `ui/check/TwitchCheckScreen.kt`.
- `MinuteWatched.reachable` opens the watch time address without a report.
- `LiveRequestsCheck` (core test, skipped without `UV_LIVE_CHECK=<channel id>`) asks Twitch the same signed out.

## For later changes

- A new website mutation: a line in `AccountChange` and a row in `CheckItem` (a test compares the two).
- A new stored read (persisted hash): add it to `STORED_READS` in `SafeRequests.kt`, or the check refuses to send it.
- A new stored mutation: add its hash to `STORED_CHANGES`.

## Decisions

- Left out: mutations without any input (take off the global badge, mark Shouts as seen), since they can't be given
  something that doesn't exist. Official API changes (moderating, polls, stream info) aren't rehearsed: that API has no
  harmless way. Their reads on the user's own channel are tried instead.
- "Works" on a rehearsed row means that Twitch still takes the request. Whether it then wants its integrity check is what the
  "Twitch's security check" row says.
- The channel tried on is the most watched live one the user follows, else the most watched one on Twitch.
- Polls, predictions, rewards and ads of the own channel are only tried for affiliates and partners.
- The debug log gets each row's outcome (tag `check`), never Twitch's words: those can name a channel.

## Untested

Signed out, all rehearsals and most reads ran against the real Twitch. With a real login nothing did, and the event
sockets, chat, 7TV/BTTV/FFZ, earlier messages and the watch time address can't be reached from where it was built.

## To check on a phone

- [ ] Settings › Twitch check › Check now: finishes in about half a minute, and nothing changed on the account
- [ ] Rows that fail although the feature works in the app (the check is wrong then): share the results
- [ ] "Twitch's security check" with the TV login connected
- [ ] Leaving the page while it runs and coming back; Share and Copy: no account or channel name in the text
- [ ] As a guest: rows that need a login say so
