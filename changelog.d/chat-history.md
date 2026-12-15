### Added
- **Load earlier messages** at the top of a channel's chat: 200 older messages per tap, first from what the phone
  kept, then from a public chat log service (logs.ivr.fi by default; any justlog / rustlog address can be set in
  Settings › Chat history). Only channels that service logs have older chat there.
- **Settings › Chat history:** how many earlier messages a channel opens with (150, 300, 500 or 800), how long the
  phone keeps chat (7, 30 or 90 days), and the chat log service (on/off and its address).

### Changed
- A channel opens with 500 earlier messages instead of 150, and recent-messages is asked for as many (it keeps up
  to 800).
- The phone keeps up to 10,000 messages per channel (was 3,000) for 30 days (was 7), 150,000 in all.
- The stream's chat keeps 2,000 lines instead of 500 before trimming the oldest, plus whatever was loaded with
  *Load earlier messages*; the multi-view chat keeps 1,000 lines and opens with up to 300 earlier messages.
