### Changed
- Busy chats scroll with less work: a new message is laid out in one go, and its menu is only built once you open it.
- More of the app is compiled ahead after an update (event bars, moderation, multi-view), so they have less to do when first opened.

### Fixed
- When something in the background fails, such as saving a setting on a full phone, only that fails: the app no longer closes.
- Lists read in several pages (followed channels, moderators, VIPs, blocked terms, Shouts, a past video's chat) no longer close the app when Twitch
  sends the same entry twice.
- Chat messages that Twitch sends without an ID no longer close the app.

### Developer
- View models take `ViewModel(screenScope())`, other scopes `safeScope(…)`, and composables that save or send `rememberSafeScope()`.
- `allPages` needs a key and lists each item once.
