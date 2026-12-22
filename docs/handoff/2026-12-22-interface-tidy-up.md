# Interface tidy-up

A pass over every screen: one look for the same kind of row, fewer copies of it in the code.

- Settings pages are built from `ui/settings/SettingsRows.kt` only: `Heading` (group), `SwitchRow`, `PickRow` /
  `ChoiceRow` / `ChoiceMenuRow` (menu), `Label` + `ChipChoices` or `Choices`, `LinkRow`, `ListedChannelRow`, `Hint`. A new
  setting uses these; its strings go into `SettingsSearchIndex` as
  one `SearchEntry` (name, summary; a choice with the setting it is `of`). Group titles are in `strings_settings.xml`.
- The latency settings moved from the Player page to Playback (page summary and search already said so).
- `ui/common/ChannelRow.kt`: `ChannelRow` for a channel in a list, `Modifier.listRow` for other rows in such a list,
  `Avatar`, `SectionTitle`. `ui/common/Badges.kt`: `LabelBadge`, `LiveBadge`. `EmptyState` takes no title where one
  sentence is enough; `ErrorNote` has the Try again button. `FullScreenDialog` is the window of drops, downloads,
  whispers and watch stats. `SwitchLine` / `CheckLine` are the on/off rows in sheets and dialogs.
- `Theme.kt` has the fixed colours that were repeated: `TwitchPurple`, `Flame`, `SupportPink` (next to `LiveRed`).
- `ChannelExtrasRow` has the channel's name before the tags (not over the video, not on the channel's page, and not when
  offline, where the line above is the name). Its height did not change.
- `ProgressBar` / `VoteRow` (ui/common/ProgressBar.kt) for every bar with a known share; `TextTab` for tab rows;
  `MenuEntry` for a menu action with its icon; `EdgeRow` for a row that scrolls sideways in a list with 16 dp margins;
  `ChipRow` for chips on several lines.
- Side pane (AppNav): 840 dp wide and 480 dp high. By width alone every larger phone on its side got it.
- `LightStatusBarIcons` where the status bar lies over black (channel in portrait, multi-view). It waits a frame, because
  MainActivity sets the icons for the theme in the same one.
- A row whose buttons belong at the end gives its text `Row(Modifier.weight(1f)) { Text(weight(1f, fill = false)) … }`.
  `weight(1f, fill = false)` beside a tiny spacer doesn't hand on the room the text leaves, and the buttons bunch up.
- `BrowseViewModel.typed` is the search box's text; `state` arrives a moment later, which lost letters.
- A message's menu has Mention and Reply only where `ChatDecor.onMention` is set (not for guests or past videos).
- `ChatLabel` (ChatHighlight.kt) is the small line in or over a chat message. Text with only a `fontSize` keeps the theme's
  24 sp line height, which leaves a gap over small text: give it a `lineHeight` too (`LINE_HEIGHT`).
- `twitchPurpleText` (Theme.kt) for text and small icons in Twitch's purple; `TwitchPurple` is for areas.
- The controls over the video stay while the player's menu is open (`WhileOpen`, also in past videos): the menu closes with
  them.
- `AppDropdownMenu(fromEdge = …)` for a menu whose button sits at the screen's right edge.
- `canTurnScreen()` hides the full screen button where Android 16 ignores an app's orientation (600 dp and wider).
- Left alone on purpose: the points bar and its buttons above chat, the stats boxes, the category grid, the animations.

## To check on a phone
- [ ] Settings › Playback and Player: the groups, and the delay settings now under Playback.
- [ ] Settings with a large font: chips wrap, long choices in the menu pills keep two lines.
- [ ] Following: Offline and Activity rows, a missed streak with Save, long press on a row.
- [ ] Channel screen as a guest and logged in, with many tags: name, tags, bell, Follow on one line.
- [ ] A whisper conversation: back, delete with its question, the keyboard over the message box.
- [ ] Landscape on a phone: full-screen video with chat; on a tablet still the start screen beside the channel.
- [ ] Light theme: open and leave a channel; the clock is light over the player and dark again after.
- [ ] Light theme: names in a busy chat; a past video's top.
- [ ] Browse: scroll down, tap search, type fast; come back from a channel (the keyboard stays closed).
- [ ] Following with streams in the multi-view: scroll down and up, the button folds and unfolds.
- [ ] Player menu: open it and wait ten seconds; it stays, and the buttons go a few seconds after it is closed.
- [ ] Drops window while it reads: the spinner takes the refresh button's place.
