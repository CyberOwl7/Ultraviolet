### Fixed
- **Load earlier messages** no longer fails on the first taps in big channels: the chat log service can take 20 s
  or more there, so it now gets 45 s, and a tap that still runs out of time keeps its progress for the next one.
  Fewer requests are needed to find where older chat starts. Failures are written to the debug log.
