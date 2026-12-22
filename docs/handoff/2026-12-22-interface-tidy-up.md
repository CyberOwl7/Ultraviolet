# Interface tidy-up

A pass over every screen: one look for the same kind of row, fewer copies of it in the code.

- Settings pages are built from `ui/settings/SettingsRows.kt` only: `Heading` (group), `SwitchRow`, `PickRow` /
  `ChoiceRow` / `ChoiceMenuRow` (menu), `Label` + `ChipChoices` or `Choices`, `LinkRow`, `ListedChannelRow`, `Hint`. A new
  setting uses these; its strings go into `SettingsSearchIndex`. Group titles are in `strings_settings.xml`.
- The latency settings moved from the Player page to Playback (page summary and search already said so).
- `ui/common/ChannelRow.kt`: `ChannelRow` for a channel in a list, `Modifier.listRow` for other rows in such a list,
  `Avatar`, `SectionTitle`. `ui/common/Badges.kt`: `LabelBadge`, `LiveBadge`. `EmptyState` takes no title where one
  sentence is enough; `ErrorNote` has the Try again button. `FullScreenDialog` is the window of drops, downloads,
  whispers and watch stats. `SwitchLine` / `CheckLine` are the on/off rows in sheets and dialogs.
- `Theme.kt` has the fixed colours that were repeated: `TwitchPurple`, `Flame`, `SupportPink` (next to `LiveRed`).
- `ChannelExtrasRow` has the channel's name before the tags (not over the video, not on the channel's page, and not when
  offline, where the line above is the name). Its height did not change.
- Left alone on purpose: the points bar and its buttons above chat, the stats boxes, the category grid, the animations.

## To check on a phone
- [ ] Settings › Playback and Player: the groups, and the delay settings now under Playback.
- [ ] Settings with a large font: chips wrap, long choices in the menu pills keep two lines.
- [ ] Following: Offline and Activity rows, a missed streak with Save, long press on a row.
- [ ] Channel screen as a guest and logged in, with many tags: name, tags, bell, Follow on one line.
- [ ] A whisper conversation: back, delete with its question, the keyboard over the message box.
- [ ] Drops window while it reads: the spinner takes the refresh button's place.
