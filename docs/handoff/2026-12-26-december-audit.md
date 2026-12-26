# Audit of 1.9.2: unused code, usability, visuals, performance, security

Tools over the whole code (detekt, copy-paste detection, lint, compiler warnings, OSV for the direct libraries) and the screens
drawn in Robolectric in dark, light, German and 1.5x text, with checks for contrast, cut text and missing labels. Nothing ran on
a phone.

- `WatchStreaks.sawLive(streams)` / `sawOffline(sessions)`: every edit stores the whole streak file and wakes everything that
  shows a streak, so note many channels with these, not in a loop.
- `Player.videoQualities()` (`ui/player/VideoQualities.kt`) lists the qualities for both players.
- A chat row merges its texts for screen readers (`MessageRow`); anything tappable added inside a row needs semantics of its own.
- Security: exported components, incoming links, pending intents, web views, network rules, backups, log-out and the workflows
  were read again; nothing to fix. None of the 37 direct libraries has a known hole.
- Looked wrong but fine: long page titles (they shrink), Multi-view without a title in portrait, faint buttons (disabled).
- Left: compiler warnings about Material's deprecated sheets, sliders and lists need its new API, a change of its own.

## To check on a phone
- [ ] TalkBack: a message is read whole, double tap and hold opens its menu, links in it can still be opened.
- [ ] A cheer on the light theme.
- [ ] Quality menus of a live stream and a video; the side pane on a tablet.
