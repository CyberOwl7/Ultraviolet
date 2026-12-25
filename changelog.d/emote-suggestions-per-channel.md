### Added
- Emote suggestions handle numbers: a single digit finds 4Head, and "moons" finds moon2S, "head4" and "4 head" find 4Head,
  "five head" finds 5Head and "based" finds B4SED.
- After `@`, people are also found by a word inside their name, without its numbers, and with a typo.

### Changed
- Emote suggestions know each channel: the emotes you send and pick in a channel come first there, followed by the ones its
  chat uses most and the channel's own. An emote you use in one channel is known in the others too.
- What you use now counts more than what you used months ago, and after an emote, the ones you usually send with it come
  sooner.
- The emote picker's search learns from what you pick, and the multi-view's chats count for suggestions too.

### Fixed
- With hundreds of emotes used, a new one never made it into "Most used".
