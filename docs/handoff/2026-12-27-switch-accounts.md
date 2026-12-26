# Several accounts, switched without logging out

One account is in use, the others are parked in `files/accounts/<user ID>` (`session/ParkedAccounts`). Tested in the container
with unit tests and by starting the whole app in Robolectric with prepared accounts (Keystore and restart replaced by stand-ins).
Nothing ran on a phone or with a real login.

- **How:** DataStores can't be swapped under the running app, so `AccountSwitcher` ends what runs as the account
  (`AccountCleanup.beforeSwitch`), notes the wish in `accounts/switch.json` and starts the app anew (`restartApp`, shared with
  Backup & restore). `ParkedAccounts.atStart`, in `UltravioletApp.onCreate` before any store opens, copies the account in use, prepares
  the other one's files, then only moves finished files. It can be cut short at any point.
- **Adding** an account is a switch to none: the login screen comes up, with the parked accounts on it.
- **What goes with an account:** `ParkedAccounts.STORES` and `FILES`, about what a logout clears. Settings kept in such a store stay in
  place (listed there by key). A new store about an account's viewing or streaming goes there *and* in `clearAccountData`.
- Stream reminders stay with the phone: their WorkManager jobs go on whoever is logged in. A logout still clears them all.
- Logging in with an account that is parked already gives it back its records, with one more restart.
- An account whose login ended keeps its records and can be switched to; the login screen then says whose login it was. Logging in
  with yet another, new account from there still clears the ended one's records (a copy is kept), as before.
- Parked logins are renewed weekly while the app runs (`renewLogins`). The switch waits for a token exchange under way, as a refresh
  token works once (`SessionStore.undisturbed`).
- Backups cover the account in use only. They now carry its user ID; records of another account are left out of a restore and
  of the repair of a damaged store. Backups from before this have no ID and are restored whole.
- `relogin_other_account` gave way to `accounts_relogin_other`, as the advice changed; its translations went with it.

## To check on a phone (two accounts)
- [ ] Menu › Switch account › Add account: the app restarts to the login screen by itself; "Go on as" leads back.
- [ ] After logging in with the second account: its follows, no streaks or watch stats of the first.
- [ ] Switching back: logged in at once, streaks, watch stats and whispers as before; Bits, points and redeeming still work.
- [ ] Switching while a stream plays, while a lurk runs and from picture-in-picture's app.
- [ ] Logging out of the account not in use, from the list; logging out of the one in use leaves the other on the login screen.
- [ ] After more than a day on one account the other still opens logged in.
