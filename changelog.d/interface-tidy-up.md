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
- Start screen: the app's name and buttons at the top read clearly over a list that scrolled under them, and the "Watch
  together" button shrinks to its icon while scrolling down and no longer covers the last card.
- Past videos and clips on a channel's page ask guests to log in instead of saying that loading failed, and the page's ⋮ menu
  is in its title bar.
- Message, player and stream menus have an icon for every action. Guests no longer see Mention and Reply, which need a login.
- Settings: the twitch.tv login card is short, with its details under Advanced, and the TV login card shows once there is a
  twitch.tv login to add it to. Long explanations on the Watch streak page are shorter.
- Polls, predictions and drops use the same bars, with the names of a prediction's sides in the normal text color.
- A message's menu starts with Reply and Mention, then copying, then the author; the player menu's rows line up.
- Chat: small labels over messages (first message, redeemed rewards, replies) take less height, text lines up with the
  stream info above, and highlighted messages have a quieter background.
- App text uses American spelling throughout (color, gray, canceled).

### Fixed

- Stream cards: the last line was cut off by the card's round corner, and a long category name by its edge.
- The waiting circle under the twitch.tv login page was squashed, and small icons in the pinned message, the reconnecting
  bar, the mini player and signed-in pages were drawn too small.
- A phone held sideways plays the stream full screen with chat again; the layout with the start screen beside the channel is
  for tablets and unfolded foldables, and had squeezed the video into a small strip.
- The buttons over the player, on multi-view tiles and at the top of Following and Browse sit at the edge, and the volume's
  number stays on one line in a narrow player.
- Browse: the search button goes to the search box when the list was scrolled down, and fast typing no longer loses letters.
- Light theme: the clock and battery were dark on the player's black strip. Past videos have that strip too.
- Rows of tags, categories and unfinished videos on the start screen scroll to the screen's edge instead of being cut at the
  margin.
- Multi-view: live banners leave most of the chat's room to the chat in landscape too.
- Past videos: the last chat line ran under the navigation bar.
- Settings search shows each result by the setting's name with its explanation under it, and a choice with the setting it
  belongs to. It finds the third-party proxy, puts matches at the start of a word first, and opens the right page for the
  stream token settings. The date format shows today's date as its example.
- Long poll and prediction titles, category names and conversation names end in "…" instead of being cut off.
- The player's menu closed by itself after a few seconds, along with the buttons over the video; also in past videos.
- Multi-view: the streams jumped up when the bar above them went; they now move with it.
- Tablets and unfolded foldables on Android 16 and later, where an app can't turn the screen: the full screen button, which
  did nothing there, is gone, and its gesture hides the chat instead.
- Menus of buttons at the screen's edge touched the edge.
- Screen readers say what the "Watch together" button is, and watch stats say "1 day" instead of "1 days".
- Dark names in pinned messages and Twitch's purple in small text are lighter in the dark theme (darker in the light one).
  In the light theme, pale names in chat and the latency's amber and green are darker, so they can be read.
- Unfinished videos show the time left also when the channel's name is long.
- The colored edge of sub, raid and announcement cards runs along the whole card, and percentages of polls and predictions
  are rounded instead of cut (64% and 35% now read 65% and 35%).
- Times under a minute say "now" instead of "0 min. ago".
- Browse no longer says that nobody is live with a tag when the search for it failed.

### Developer

- Shared interface parts in `ui/common` (`ChannelRow`, `Avatar`, `SectionTitle`, `LabelBadge`, `LiveBadge`, `ErrorNote`,
  `FullScreenDialog`, `SwitchLine`, `CheckLine`, `ProgressBar`, `VoteRow`, `TextTab`, `MenuEntry`, `EdgeRow`, `ChipRow`) and
  `ui/settings/SettingsRows.kt` replace each screen's own copies.
