# "Watch streak kept" in a channel with streaks off (StreakEarned.activeStreak, WatchStreaks, PointsRow)

- Report (chromuchromu, streaks off; Twitch's own app shows no streak there): chat card and notification "kept
  your watch streak, +300", points line "Watch streak kept" with no number, and the user thinks no points came. So
  Twitch sent a points-earned event with reason WATCH_STREAK there; the app took it at face value.
- Checks: (1) StreakEarned asks Twitch's streak (RewardList, which leaves out suspended streaks) before acting; a
  real bonus needs an existing streak (2+ streams), so Twitch's count > 0 or a known stored count > 0, else the
  event is ignored and logged ("Watch streak bonus event ignored (+N, balance B)"). Can't ask: taken as before.
  (2) WatchStreaks.recordCount clears the kept stamp on a confirmed 0 (also wipes the stale one on chromuchromu).
  (3) PointsRow never shows "kept" where the channel's points settings say streaks are off (points.streaksOff).
- Rejected: getting the number from batchGetWatchStreaks (all the viewer's streaks; in another client's schema,
  unused there, unverified); moot here since the channel has no streak.
- Debug log (beta.45) backs it: chromuchromu read 0 on joining (14:50:36), "+300" event 68 s later, 0 again on
  rejoining (15:07:10); aurateur's real one read 29 before its +450 and 30 right after (accepted by the check).
  Both bonus log lines now name the channel ID and the event's balance.
- Unconfirmed: that no points were credited (the log line has the event's balance to compare next time); whether
  chromuchromu's points settings read as streaks off (watchStreakPoints all 0) or only RewardList shows it.
- Untested: not compiled here (no Android SDK).
