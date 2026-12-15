# Streak text matches Twitch: first streak shown without reopening, broken streaks cleared

- Report 1: a streak at 0 that goes to 1 never showed text while watching; only after reopening the stream. No
  "kept" bonus is paid for a first stream, and the in-session 5-minute re-reads didn't bring the 1.
  Fix: when the stream counts as watched here (WATCHED_AFTER_MS, 10 min; recordWatched) and Twitch has told no
  streak (none stored, or 0), a display-only marker (first_<channel>) makes `streak()` show a 1-stream streak; Twitch
  is re-read right away, after 20 s and 90 s. A count above 0 removes the marker (a 0 read just after doesn't: Twitch
  lags then); it also stops showing 12 h after it was set.
- Report 2 (broken streaks): Twitch gives no streak object for a viewer without a streak, and the parser treated that
  like "unknown", so a broken streak's old number kept showing. Now parseWatchStreak returns count 0 when the answer
  has the viewer's `self` but no streak (no milestone, no value, or "0"); null only without `self`/channel or with a
  non-number. 0 is stored like any count and never shown ("no streak"); `streak()` hides it (kept-only text still).
  Clearing a known count (> 0) takes two "no streak" reads in a row (zero_<channel>), so one odd answer can't
  wipe a real streak; a broken streak's old number goes at the next read (within ~5 min while watching).
- Reminders: StreakWorker's recheck goes by Twitch's stored count (countState), never the marker; a stored 0 now lets
  it see a first stream that didn't count ("hasn't moved"), which it couldn't with no count at all.
- Tests: WatchStreakParseTest added; ChatConnectionTest's "milestone null" case now expects WatchStreakInfo(0, null).
  Not run here (no Android SDK / Gradle cache).
- Untested on a phone: check a channel with no streak (text ~10 min in) and one whose streak broke (old number gone).
