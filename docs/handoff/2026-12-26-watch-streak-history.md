# Watch streaks: progress and history

A window for all streaks (`ui/streaks/`) and a stored history per channel (`streaks/StreakHistory.kt`). Drawn and tested in
Robolectric with made-up data; nothing ran on a phone or with a real login.

- An event is only what Twitch said: its count, its bonus, or its answer after a stream (suspended, intact, gone). What played
  here isn't in it. Without the twitch.tv login only milestones shared in chat are known.
- Bonus and count come apart and are put together: a count within an hour after the bonus, a bonus within 2 minutes after the count.
- Twitch's plain answer leaves out a suspended streak. An "ended" is taken back when the same or a longer count returns within two days.
- Opening the window asks Twitch about at most 60 channels, those live or just missed first, each at most every 10 minutes.
- `MissedStreamFinder` is Following's "Save", moved out so the window can use it.
- New texts are English only, as usual for a new feature.

## To check on a phone (twitch.tv login)
- [ ] The counts match twitch.tv, and a channel's first history line is the streak from before the update.
- [ ] After a stream that counted: one new line with the count and the points, not two.
- [ ] A missed stream: "Save the streak" opens its past broadcast; once Twitch confirms it, the history says "Saved".
- [ ] Back in a channel's page of the window returns to the list; opened from a stream, it closes the window.
