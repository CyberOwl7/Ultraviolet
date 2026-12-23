# Interface overhaul

Every screen was drawn and looked at, and what looked bare, crowded or cut off was redone. Behavior is unchanged except
where noted.

- `ui/common/Skeleton.kt`: `streamPlaceholders` / `channelPlaceholders` for a grid that has no data yet and no error.
- `ErrorNote` is a quiet card, `EmptyState` has its icon in a circle. Use them instead of a red or bare `Text`.
- `GuestLoginCard` (ui/login/GuestLoginRow.kt): "log in to see this" in place of a list.
- `CardActionRow` / `CardAction` (ui/chat/CardActions.kt): round buttons with a label, for the viewer cards.
- `ChannelScreen`: a window 600 dp or wider that is at least 1.4 times as high as wide (`TALL_RATIO`) stacks video over
  chat. Foldables (nearly square) keep them side by side.
- The points bar measures its room (`BONUS_NAME_MIN_WIDTH`, `POINTS_NAME_MIN_WIDTH`) and drops words before anything is
  cut off; `StreakChip` does so by itself. Its buttons and height are as before.
- Settings: `SettingsCard` groups rows on the main list. `Choices` (radio buttons) is gone: use `ChoiceRow` (menu), or
  `ChipChoices` for two or three short ones. The separate Settings screen has the same small title bar as all others.
- `Color.noLighterThan` (ChatText.kt) darkens a color to a given lightness; 7TV gradients use it on the light theme.
- Left alone on purpose: the points bar's buttons, the stats boxes, the category grid's centered last row, animations.

Drawn with stand-in data in dark, light, large text, tablet, foldable and landscape; not run on a device.

## To check on a phone
- [ ] Start screen: open it cold on a slow connection; placeholders pulse, then the streams fade in.
- [ ] Following › Activity: days, reminders; Offline: "Last live …" lines.
- [ ] Browse: category tiles, pinch to more or fewer columns.
- [ ] Channel with the bonus ready and a streak, with large text: nothing above chat is cut off.
- [ ] A tablet held upright: video on top at full width; turn it, and back.
- [ ] A viewer's card: Mention, Reply, Whisper, Channel; as a moderator too.
- [ ] Rewards: both chips, and the limit for redeeming without asking.
- [ ] Whispers: a long conversation, a short one, the keyboard over the box.
- [ ] Settings: search, each menu under Chat and Appearance, log in and out, connect the TV login.
- [ ] Login: inside the app, in the browser (the code), as a guest; on its side the page scrolls.
- [ ] 7TV gradient names on the light theme, with scrolling still smooth.
- [ ] Moderation: pictures, a live channel, an error with Try again.
