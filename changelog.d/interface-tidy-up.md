### Changed

- Settings: every page is made of the same rows. A tap anywhere on a switch's row switches it, short choices wrap onto a
  second line instead of running off the screen, and long pages (Playback, Player, Chat, Appearance) have titled groups.
- Settings: how far behind live to play is under Playback, where the page list and the search already said it was.
- Following and Browse: channel rows look the same in every list, with the press highlight around the picture. Empty lists
  say why in the middle of the page, and a list that couldn't be loaded has a Try again button.
- The channel screen shows the channel's name in front of the stream's tags; a tap opens its page.
- Channel pages: a live channel has the LIVE label, viewers and category on one line and its title under it, instead of a
  block of red text, and guests no longer see an empty grey bar.
- Drops, downloads, whispers and watch stats share one window layout.
- Deleting a whisper conversation asks first.

### Fixed

- Stream cards: the last line was cut off by the card's round corner, and a long category name by its edge.
- The waiting circle under the twitch.tv login page was squashed, and small icons in the pinned message, the reconnecting
  bar, the mini player and signed-in pages were drawn too small.
- Long poll and prediction titles, category names and conversation names end in "…" instead of being cut off.
- Browse no longer says that nobody is live with a tag when the search for it failed.

### Developer

- Shared interface parts in `ui/common` (`ChannelRow`, `Avatar`, `SectionTitle`, `LabelBadge`, `LiveBadge`, `ErrorNote`,
  `FullScreenDialog`, `SwitchLine`, `CheckLine`) and `ui/settings/SettingsRows.kt` replace each screen's own copies.
