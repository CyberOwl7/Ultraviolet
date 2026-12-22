# Easier for newcomers

Small changes to the start screen, Settings and guest mode; nothing was run on a device (compile and unit tests only).

- `ui/common/EmptyState.kt` (icon, text, buttons) on Following: no channels, or nobody live. `BrowseState.nothingFound`
  (`searchedFor`) shows "Nothing found" only for the answered text.
- Guests: `ui/login/GuestLoginRow.kt` and `AppActions.logIn`, which leaves guest mode for the login screen. The stream
  playing ends then. The in-place login (`ReloginScreen`) was not used: view models made for a guest (Browse, chat,
  follows) would stay as they are.
- `SettingsPage.group` (`SettingsGroup`): a new page needs a group; pages are listed in enum order within it.
- Defaults for new installs only: `OnboardingViewModel.checkIntro` sets tab names on (`HomePrefs.navBarLabels`) and
  stats boxes off when the intro is due, and never over a choice already made. The stored defaults didn't change, so
  apps in use look the same.
- New strings are in `strings_start.xml`.

## To check on a phone
- [ ] Tab names with three and four tabs, at a large font size too (names give way: open tab only, then icons).
- [ ] Following as a guest and with a login but no follows; the buttons.
- [ ] Guest: Log in under chat and in multi-view, then the login itself.
- [ ] Fresh install: names on the tab bar and no stats boxes from the first stream on.
