# Simplify and code review of PRs 1-18

Scope: Kotlin added since the repo reset (f2977c1..1.8.28). Small cleanups and five bug fixes are in this branch
(see `changelog.d/code-review-cleanup.md`). Untested on a device; CI's `test` check is the compile check.

Larger refactors found and left for later:
- Watched minutes are counted in three places (`WatchReporter`, `BackgroundLurk`, `MultiViewModel.reportWatchedMinutes`),
  each with its own stream cache; the two-credited-channels cap only covers multi-view tiles. One playback registry
  in `WatchReporter` would own counting, caching and the cap (and give Drops its "playing anywhere").
- Multi-view viewer card and banners copy `ChannelChatViewModel.openCard`/`setBlocked`, `ViewerCardSheet` and
  `LiveBannersViewModel`; a shared card loader and an actions interface for the sheet would remove ~170 lines.
- `IntegrityGrabber.attachHidden` copies `BonusClaimer`'s hidden-WebView attach; worth one shared helper.
- `ChatSource` lists the chat-card sources twice (logged in / out); build one list and `merge` once.
- Player notes keep clear of the controls with fixed heights (`PlayerBox` `CONTROLS_ROW`); measuring the rows would
  hold up to layout changes.
- "Load earlier messages" is a list item, so every `jumpToNewest` adds `+ header`; an overlay would avoid that.
- `DropFarm`'s channel → campaign map is lost on process restart; storing the campaign on the lurk session fixes it.
- OBS: `loadAll` runs ~10 requests one by one, and commands re-fetch what their echo events fetch again.
- Quiet-hours check and notification-permission check are copied in 4-6 places; a helper in `NotificationPrefs`.
- `DropBarViewModel` polls the session every 5 min while its screen sits in the back stack.
