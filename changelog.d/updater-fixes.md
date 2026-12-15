### Fixed
- **In-app updates:** Android 12 and newer now install an update without asking each time, as intended (the app
  was missing the permission for it, so Android always asked).
- **In-app updates:** if Android's confirmation went missing (its notification swiped away), the update dialog no
  longer stays stuck over the app: it can be closed, and *Start the install again* restarts the install.
- **In-app updates:** after an update a notification offers to open the app again (Android closes the app to update
  it and doesn't reopen it; the old text said it restarts by itself).
- The update dialog no longer opens on top of the one-time creator support question; it waits until that is answered.
