# Back closes the chat keyboard; watch streak count re-read when the bonus arrives

- Back: `ChatInput` has its own `BackHandler`, on while the chat box has focus; it clears focus (keyboard down, cursor
  gone, as before the box was tapped). It's composed after ChannelScreen's minimize handler, so it goes first.
  If the keyboard itself takes the first back (some setups), the next back clears the focus; the one after minimizes.
  Multi-view's chat box not changed.
- Streak: report: the notification and "kept" came, but the count stayed until the stream was left and reopened
  (the reopen reads it at once; while playing it was only re-read every 5 min). So Twitch's count (RewardList GQL)
  is right; it was just read too late. Now, while the channel plays, a new `keptAtMillis` (StreakEarned's
  recordKept) triggers re-reads right away, after 20 s and after 90 s.
- Rejected: raising the shown count by one locally on the bonus (first attempt, reverted): needs guards for repeated
  events, counts already including this stream and broken streaks; pointless while Twitch's own count is right.
- Untested: not compiled here (no Android SDK); check both on the phone.
