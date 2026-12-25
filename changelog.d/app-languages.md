### Added

- **Ultraviolet in fourteen more languages:** Brazilian Portuguese, Chinese (simplified and traditional), French, German,
  Italian, Japanese, Korean, Polish, Russian, Spanish, Swedish, Turkish and Ukrainian. It follows the phone's language.
- **Language** in Settings › Appearance: Ultraviolet in another language than the phone. On Android 13 and later Android's
  own per-app language setting shows the same choice.

### Changed

- Numbers, dates and shortened counts ("1.2K") are written the way the app's language writes them.
- Rows of buttons that don't fit side by side go on below instead of being squeezed, and long page titles get smaller before
  they are cut off.

### Fixed

- "1 replies", "1 messages" and other counts of one are written correctly.

### Developer

- Texts that were written in the code (login, clips, network errors, notes when a stream starts, chat events, 7TV and Shared
  Chat lines, the Twitch check) are string resources now; `core/twitch` lists its sentences in `text/CoreText.kt`. See *Texts
  and languages* in `docs/DEVELOPMENT.md`.
