# Streak saves: live again first, and telling Twitch

The two streak problems `2026-12-25-open-issues.md` had left open. Nothing ran on a phone or with a real login.

## Live again before the save
- `WatchStreaks` keeps one session per channel, so a new stream overwrote a missed one that was still waiting. `begin()` now moves
  the missed session and its records to `<channel>_owed` first, if it can still be saved (`Missed` or `Saving`).
- One missed stream is kept besides the latest. Of two that wait, the earlier one stays; once it was handled, the later one takes its place.
- `StreakWorker.saveOwed` runs before the lurks: third-party guides say the new stream only raises the count once the missed one is saved.
- `StreakSaveService` only knows the channel. `recordOf` finds where the stream's records are, also when they move while it plays.
- `owed()` drops the records once Twitch says the streak is intact or gone, or the 24 hours are over.
- Following still shows the live stream's status only. A missed-stream notification for such a channel has its own ID, so the live
  reminder doesn't replace it.

## Telling Twitch (`ReplayReporter`)
- The form comes from public code of other Twitch clients that read it off twitch.tv's player. One of them notes that the spade
  reports alone didn't save a streak, and that `updateUserViewedVideo` every 20 s is how Twitch knows a video was watched. So both are sent.
- Checked without a login: Twitch's schema takes the mutation (dry run), and the clip token query's answer has the clip's number.
- Side effect: Twitch remembers where the past broadcast was left ("continue watching" on twitch.tv).
- Same switch as the live reports. Sent for background saves and for a video or clip opened to save a streak, not for other videos.
- **Not known: whether Twitch counts it.** The log says so after a save: "After the stream in channel …, Twitch says: Intact".

## To check on a phone (twitch.tv login, a streak of 3 or more)
- [ ] Settings › Twitch check: "Save a streak with a past broadcast" passes.
- [ ] Miss a stream with auto-lurk on. The debug log shows "Streak save: reported to Twitch as watched", and about 20 minutes after the
      save whether the streak is intact.
- [ ] A missed stream with quiet hours or low battery holding the save back, then live again: the save starts at the next check.
