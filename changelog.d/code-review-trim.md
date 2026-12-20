### Fixed
- **Emote suggestions:** typing after `:` could freeze the chat box for a moment (or longer) when a channel had an
  emote whose name is many one-letter words, such as `a_b_c_d_…`; such names are now matched in an instant.

### Developer
- Removed code nothing used: the Helix chatters request (`getChatters`, `Chatter`, `ChattersPage`),
  `QualityLimits.bestVariant`, unused imports and the unused Compose `ui-tooling-preview` dependency.
