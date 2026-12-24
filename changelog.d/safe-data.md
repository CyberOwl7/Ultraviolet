### Added

- **Copies on this phone** (Settings › Backup & restore): the app keeps a copy of your settings, lists, moderation notes and
  watch stats once a day, and before a logout or a restore. Tap one to go back to it.
- Backups now have your moderation notes, watch stats, night mode and where you left off in videos.

### Changed

- A restore checks the file first, leaves out damaged parts, and undoes itself if the app keeps closing with it.
- A saved backup is read back to make sure it is whole.
- Deleting a download, a moderation note or the kept chat messages, and resetting the data use counts, asks first.
- Highlights and filters: regular expressions and words with many `*` that could make chat stand still aren't used. Settings lists them.

### Fixed

- A damaged settings file no longer keeps the app from starting. It comes back from the last copy.
- Offline videos are no longer deleted when their list gets damaged or lost.
- A short fault of Android's key storage no longer logs you out of everything for good.
- Watch stats and chat history survive a phone clock that is wrong for a while.
- Lists the app can't read in full keep what can be read, and the rest is kept aside.
- Whispers of the last account are deleted at a login with another one also when its login had expired.

### Security

- Updates without a checksum from GitHub aren't installed.
- A restored file can't turn on sending streams through someone else's server.
- Answers without an end from emote, chat log and other services can no longer use up the phone's memory.

### Developer

- `make-key` makes the key's password with the system's cryptographic random numbers, and keeps an old password file whose
  key is missing.
