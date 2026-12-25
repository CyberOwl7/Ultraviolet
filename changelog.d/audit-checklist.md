### Added

- A video on mobile data follows the **data saver** like a live stream: stopped with "Play anyway", capped, or sound only. Fully saved
  videos always play.
- When Android doesn't let the app watch a missed stream by itself, the notification says so right away and names the setting.

### Changed

- **Auto-lurk** also runs in quiet hours set to "No notifications"; "No checks" still holds it back. It runs without the notification
  permission too.
- Stop on the lurk notification: a watch streak channel whose streak is still to keep may be lurked again after an hour.
- **Video downloads** wait for Wi-Fi when the data saver has anything set for mobile data, or the day's limit is used up.
- **Logging out** also removes watch stats, stream info presets, the Network list, schedule reminders and used rewards. A copy of
  the lists and stats stays under Backup & restore.
- "Log in again" refuses another account: log out first. "Continue without login" after an expired login forgets the twitch.tv and TV
  logins too.
- Follows, claims and cheers use the TV login only when it, the app's login and the twitch.tv login are one account.
- User script rules without a domain run on twitch.tv only, no longer on payment pages.
- The row with your points and the two list buttons always shows above chat when you are logged in.
- Chat search goes through all 10,000 messages kept for a channel.
- A stream without a network for 10 minutes stops while the app is out of sight, to save battery. The OBS remote disconnects after 5
  minutes out of sight and comes back by itself.

### Fixed

- Streams between two checks are found also for channels that keep no past broadcasts, and streams still to keep are lurked before the
  check goes through the offline channels.
- Downloads that lost their network go on by themselves, also with the app closed.
- Points spent on another device or on twitch.tv change the balance right away.
- A drop that couldn't be claimed says so. Turning off farming ends the running farm lurk at once.
- A timeout from the chat history no longer strikes messages sent after it ended.
- A chat opened in the moment Twitch moves the connection no longer stays silent.
- Schedule reminders ask for the notification permission, move with the stream, and stay quiet when it was cancelled.
- Restoring a backup no longer announces every channel that is live as having just started.
- Top streams show in Browse also when the top categories don't load. Previews no longer push emotes out of the image cache.
- OBS remote: addresses like `[fe80::1]:4455` work, and a first read that fails is tried again.
- Rewards: buttons wait while a change is being saved, and all open redemptions are read, not only the first 50.
- With "Cut the connection", nothing goes out on mobile data in the first moments after a start either.
- After a logout, the old account's screens stop loading and the Live now widget is refreshed.

### Developer

- The debug log tells refusals and failures by kind only (`DebugLog.reason`).
- Reconnect waits start over only after a connection held for 30 seconds (`Reconnector`).
- `ViewerGql.lastStreams` reads the last stream of up to 100 channels in one request.
