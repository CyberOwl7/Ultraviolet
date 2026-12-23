### Changed

- The words on buttons for the same action are the same everywhere (Cancel, Save, Refresh, Try again, Delete).

### Fixed

- Settings search finds the settings it had missed: follow raids, clip previews in chat, pronouns, what to do at the daily
  data cap, and the notification rules.
- Followed categories no longer appear unseen above the top of the Following page while it loads.
- Opening a link from a past video's player says so when the phone has no browser.

### Developer

- More shared interface parts in `ui/common` (`ConfirmDialog`, `BackTopBar`, `ChipChoices`, `rememberCopy`, `openOrTell`,
  `FullscreenButton`), and a test that every settings row can be found by the search.
