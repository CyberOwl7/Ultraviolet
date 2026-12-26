### Changed
- While a past broadcast or clip plays to save a missed watch streak, Twitch is told that you watch it, as its own player does (*Report minutes watched*, needs the twitch.tv login). Before, only live streams were reported.
- Twitch check: tests the request that tells Twitch how far a past broadcast was watched.

### Fixed
- A missed stream is no longer forgotten when the channel goes live again before its watch streak was saved: it can be saved for its full 24 hours, and goes ahead of the lurks.
