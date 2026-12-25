# Predictions, polls, raids, resubs and community goals

Viewers can now take part from the app. The requests were checked against Twitch's live schema without a login (with one field
that doesn't exist, so nothing ran); **none was ever carried out, and nothing has run on a device.**

- **Core:** `publicapi/TakePart.kt` has the requests, the one read (`ViewerPart`) and the parsers; the calls are in `ViewerGql`
  (`viewerPart`, `predict`, `voteInPoll`, `giveToGoal`, `shareResub`, `joinRaid`, `leaveRaid`). All are in `TvGqlRouting`, so the
  Android TV login goes first, then the website with an integrity token.
- **App:** `ui/part/`. One `TakePartViewModel` per screen holds every channel's `ViewerPart`; `PartRules` (tested) keeps what the
  user just did until Twitch's answer has it. `LiveBannerList(channel = …)` turns the plain banners into ones to tap.
- **When it reads:** opening a channel (for the resub), a poll or prediction starting, after each action, and every 20 s while the
  rewards sheet is open. A decided prediction is read up to three times until Twitch says how it went.
- **Never charged twice:** a dialog keeps its transaction ID for the same amount until Twitch gives a final no (`isRefusal`).
- **Raids:** `live/RaidJoiner.kt`. Twitch only counts viewers who join before the raid goes, so with Follow raids the join goes out
  when the countdown appears on screen. Raids the user doesn't follow are never joined.
- **Twitch check page:** the read is the row "Predictions, polls and goals"; the changes are rehearsed there with IDs that don't exist.

## Guesses to confirm
- The least a prediction takes is 10 points and the most 250,000 per viewer (from open-source tools; Twitch's refusal is shown).
- The free vote goes out with 0 points and 0 Bits. `tokenID` of a resub is `resubNotification.token`, as the schema describes it.
- `pointsWon` is taken as everything paid back, the viewer's own points included.

## Left out
- Accepting Twitch's terms for predictions in the app: the dialog opens Twitch's page, so the user reads them there.
- Bits votes in polls, and points on a prediction without opening its dialog.

## To check on a phone (twitch.tv login)
- [ ] A small prediction: the dialog, your points in the banner, the balance under the chat, the result.
- [ ] Vote in a poll; a second vote for points where the streamer allows them.
- [ ] Go now during a raid's countdown: Settings › Debug, tag `live`, says "Raid joined". Same with Follow raids on.
- [ ] Give a few points to a community goal (rewards sheet › Goals).
- [ ] After a resub: the banner, sharing it with and without the streak.
- [ ] If Twitch refuses: tag `part` in Settings › Debug has its reason.
