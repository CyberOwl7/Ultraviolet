### Added

- **Language** in Settings › Appearance: Ultraviolet in another language than the phone. On Android 13 and later Android's
  own per-app language setting shows the same choice.

### Fixed

- "1 replies", "1 messages" and other counts of one are written correctly.

### Developer

- Texts that were written in the code (login, clips, network errors, notes when a stream starts, 7TV and Shared Chat
  lines) are string resources now; `core/twitch` lists its sentences in `text/CoreText.kt`. See *Texts and languages* in
  `docs/DEVELOPMENT.md`.
