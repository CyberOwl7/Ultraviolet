### Changed

- The words on buttons for the same action are the same everywhere (Cancel, Save, Refresh, Try again, Delete).
- Multi-view: earlier chat follows your chat filters and highlights, and a tile the data saver stopped says so, with
  "Play anyway".
- Start auto-lurk (menu and Quick Settings tile) also works when only Farm drops is on.
- `/regular expressions/` in the chat filters that could freeze the app (such as `/(a+)+$/`) are ignored.

### Fixed

- **Watch streaks and drops:** a stream the background lurk couldn't play gets its reminder; saving a streak goes on after
  a dropout; Stop on its notification is final; a watched minute Twitch didn't take is sent again; farming no longer
  picks a channel that is being lurked already.
- **Playback:** a paused or stopped stream no longer starts by itself after a network or settings change; the volume
  after unmuting is the one from before, also with the gesture; a call that ends no longer starts a stream you paused;
  chat comes up by itself when Twitch couldn't be reached at first.
- **Multi-view:** tiles come back when the network does; a playing tile is no longer covered by "couldn't load"; chat you
  missed while it was hidden goes where it belongs.
- **Chat:** text typed while a message is being sent stays; Send no longer stays off after leaving mid-send; polls,
  predictions and pins whose end was missed go away; no such banners with live events switched off; a 7TV change stays when
  the channel is opened again, and a failed switch of a 7TV set keeps the old emotes; the Follow button comes back when
  Twitch didn't answer at first; "Streak kept" no longer stays on the chip.
- **Moderation and stream manager:** `/timeout` with a huge number no longer closes the app; a user card shows a ban or
  timeout made from it; blocked terms and bans are read each time they open; old problems go once solved; stream info, polls
  and rewards say when they couldn't be loaded, with "Try again".
- **Start screen and Settings:** a failed search says so and can be tried again; schedules that couldn't be read are
  asked for again soon; pull to refresh works in a category; category alerts switched on elsewhere are no longer undone by
  the Settings page; go-live checks keep the chosen interval; a restored backup's checks start at once.
- Logging out also removes the whispers kept on the phone, and an answer meant for the last account isn't shown to the
  next.
- Settings search finds the settings it had missed: follow raids, clip previews in chat, pronouns, what to do at the daily
  data cap, and the notification rules.
- Followed categories no longer appear unseen above the top of the Following page while it loads.
- Opening a link from a past video's player says so when the phone has no browser.
- Reopening the app from Recents no longer opens the Drops window again.

### Developer

- More shared interface parts in `ui/common` (`ConfirmDialog`, `BackTopBar`, `ChipChoices`, `rememberCopy`, `openOrTell`,
  `FullscreenButton`), and a test that every settings row can be found by the search.
- `catching { }.orElse { }` in `core/twitch` instead of try blocks that had to let cancellations through.
