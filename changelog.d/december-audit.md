### Changed

- Following, the watch streak window and the streak check store what they saw of many channels in one go instead of one channel
  at a time: less work each time Following opens.

### Fixed

- Screen readers read a chat message as one item, and a long press on it opens its menu (reply, copy, user card, moderation).
- Cheers on the light theme are easy to read: the amount is as dark as names are, no longer light purple on white.
- With large text, long choices in Settings and color theme names aren't cut off, and the web login hint under Twitch presence
  isn't squeezed into a narrow column.

### Developer

- Removed unused code: two texts in every language, two injected parameters, imports, checks that were always true. The quality
  list of the live and the video player, and the start screen's navigation, are each written once.
