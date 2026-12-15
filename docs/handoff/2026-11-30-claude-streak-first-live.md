# New streak shows while watching: streak read every minute while Twitch says 0 (ChannelChatViewModel)

- Report: 0 → 1 streak didn't show until leaving and reopening. Debug log (forsen): opened 02:05:10, reopened
  02:12:11, so about 7 minutes watched. The provisional "1-stream streak" (recordFirstWatch) waits WATCHED_AFTER_MS
  (10 min), and Twitch's count was read every 5 minutes (POINTS_EVERY_MS): the read at ~5 min was before Twitch
  counted the stream, the next due at ~10. Reopening reads at once, hence "1" right away.
- Fix: the streak has its own read loop while playing: every STREAK_EARLY_EVERY_MS (1 min) while Twitch's last
  count is 0 or unknown, for the first STREAK_EARLY_FOR_MS (20 min) of playing, unless the channel has streaks off;
  otherwise every 5 minutes as before. The points loop no longer reads the streak.
- Log: "[streaks] Watch streak in <login> (Twitch): 0 → 1" whenever the read count changes (first read too), so
  the next report shows when Twitch counted the stream.
- Not changed: WATCHED_AFTER_MS (10 min) stays as the fallback for the provisional 1, and for the reminder.
- Untested: not compiled here (no Android SDK). Twitch's threshold for counting the stream isn't known (somewhere
  between 5 and 7 minutes of watching in this log).
