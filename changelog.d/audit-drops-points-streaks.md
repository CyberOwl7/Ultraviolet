### Fixed
- Watch streaks: a streak kept by a background lurk is noticed as soon as Twitch pays its bonus. Before, the app
  listened for it only while a stream played in the app itself, so a lurked stream stayed "not confirmed" and was
  checked (or lurked) again.
- Watch streaks: a background save of a missed stream that is cut short because Android ended the app (or the app
  was updated meanwhile) is tried again on the next check, or you are told. Before, it stayed "missed" with no
  further try and no notification.
- Auto-lurk: a lurk ends as soon as its stream is over, instead of keeping its place and its notification until
  its time was up; the next channel in line starts right away.
- Drops: the Drops window can no longer crash when Twitch lists a campaign, a drop or a reward twice.
- Battery: with "Report watched minutes" on, the app no longer wakes up every second while nothing plays.

### Developer
- Debug log: the minute-watched and after-stream lines no longer name the account or the channel (the channel's ID
  where one is needed).
- Bonus claim on Twitch's page: the hidden web profile is wiped also when the claim is cancelled while signing in
  or the web view can't be made.
