# Raids by default, and while lurking

Going along with raids is on unless the user turned it off (a stored "off" stays off, also on phones already in use), and it no
longer needs the app on screen.

## What was missing
- *Follow raids automatically* was off by default.
- Background lurks (auto-lurk, a notification's Lurk) didn't hear raids at all: not counted in, not followed.
- A lurk or the sound in the app's own player, with the screen off or the app left, wasn't counted in either, and was only
  followed when the app came back within a minute.

## How it works now
- `ui/live/RaidWatch.kt` (formerly `ui/multi/TileRaids.kt`): the rules for a channel that plays without its own screen, used by the
  multi-view, `BackgroundLurk` and `AwayRaids`. Follows each raid once.
- `streaks/BackgroundLurk.kt`: each lurk hears its channel's raids. The raided channel takes over the lane (`Lanes.handOver`) before
  the old lurk ends, so the foreground service never stops: Android may refuse a new start from the background.
  A lurk whose time is up waits for a running countdown.
- `LurkPurpose.Raid`: plays for the time of a turn, gives way to a streak only. The user's own lurk stays the user's (`LurkPlan.afterRaid`).
- `playback/AwayRaids.kt`, run by `PlaybackService`: the app's player while the app is out of sight. It is not stopped in between, for the
  same reason. An open channel screen makes way through `BackgroundListen.started`.

## Choices
- Streak still to keep: counted in with the raid at once, but the lurk moves on only once this stream counts or stands still for 20 s.
- Drops lurks don't follow raids: they are there for their campaign, in channels the user didn't pick.
- The raider's stream isn't lurked again for half an hour after its raid (five minutes while its streak is still to keep).

## Checked
Unit tests, and the real app against a pretend Twitch: lurks by turns, for a streak and by the user, a cancelled raid, a raided channel
that isn't live, the switch off, and the player out of sight with a stand-in for the player itself. Not tried: a phone, a real raid.

## To check on a phone
1. Auto-lurk in a channel that raids, screen off: the lurk's notification changes to the raided channel; *Settings › Debug*, tag `live`: "Raid joined".
2. Lurk in the app, screen off, the channel raids: the raided channel goes on muted, and is on screen when the app is opened.
3. The same with the sound on: no burst of volume, no gap longer than a channel change.
