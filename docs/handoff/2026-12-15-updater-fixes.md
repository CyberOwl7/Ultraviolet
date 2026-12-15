# Code check: in-app updater and creator support

- Manifest: `UPDATE_PACKAGES_WITHOUT_USER_ACTION`. `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` is only honoured
  when the installer declares it (and targets API 29+, and updates itself or is the installer of record).
- `AppUpdates.install` may run again while `Installing`: it abandons the pending session first (`session`). Settings
  and the start-up dialog offer *Start the install again* in that state; the dialog is closable while installing.
- `UpdatedReceiver` (MY_PACKAGE_REPLACED): notification "Ultraviolet X is installed" only when `installing` in the
  update store matches the new `VERSION_NAME` (set right before the install session), so Obtainium or manual updates
  stay quiet.
- `CreatorSupportPrompt` returns whether it is showing; `UpdatePrompt(hold = …)` waits for it.
- Creator support looked fine: guest mode works (ChannelDirectory falls back to the public API), rename tracking by
  ID, scheduling on logout. `CREATOR_ID` (59124404) couldn't be checked from the container (Twitch hosts blocked).
- Renamed the in-app updates changelog fragment after its topic (`in-app-updates.md`).
- Not checked on a device: needs a release-signed build installed, then an update to a newer release.
