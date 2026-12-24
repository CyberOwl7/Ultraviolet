# Automatic backups to a folder

Closes the gap left in [the security and data loss check](2026-12-24-safe-data.md): the phone's own copies go with an uninstall.

- `backup/FolderCopies.kt` (plain JVM, tested): names, what is written, what is deleted. `backup/FolderBackups.kt`: the folder's access,
  the state, the worker. The list and buttons are in `ui/settings/BackupSection.kt`.
- **A reinstall must not push out the backups it needs:** each install has a random tag in its file names and deletes
  only its own. Old installs' files stay until the user deletes them (they are small).
- A new file is read back before an older one goes. One that can't be read back at once counts as saved, but nothing is deleted for it.
- State: `files/backup_folder.json`, in no backup. After a restore on a new install the folder has to be chosen again;
  Android gives no other way.
- When: 45 s after the app's start, every 3 hours while it runs, and by a worker every 6 hours; a file only when a day has passed
  and something changed.
- Android's folder picker doesn't offer the storage's root or `Download` itself, and only cloud apps that support whole
  folders. Nextcloud is reported to; which others do wasn't tried.

Tested on a simulated phone (Robolectric, Android 14) with a pretend folder app: choosing, saving, a reinstall with the same
folder, restoring the old file, the folder gone and back, turning off. Nothing ran on a real phone.

## To check on a phone
- [ ] Choose a folder (a new one in Documents, say): a file appears in it and in the list.
- [ ] The next day, after using the app: a second file. Also with the app closed.
- [ ] Uninstall, install, choose the folder again: the old backup is listed. Tap it, restore, log in.
- [ ] Delete or rename the folder, Back up now: it says the folder can't be reached.
- [ ] A folder of a cloud app, if one is offered.
