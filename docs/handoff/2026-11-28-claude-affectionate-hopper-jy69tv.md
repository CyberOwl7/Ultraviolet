# Home's app bar replaced by a floating header pill; Settings split into pages (SettingsPage)

- Decisions: Home has no TopAppBar; `HomeScreen` overlays a header row (title or the page `PillTabBar` when the tab
  bar is at the top, plus an actions pill: search, own avatar, menu) that hides with `barVisible`. Refresh moved into
  the menu (lists have pull-to-refresh). The embedded Mod page gets top padding so it clears the header.
- Settings: main list = community note, twitch.tv login card, one row per `SettingsPage`, debug row. Pages are
  in-screen state (`rememberSaveable`, `BackHandler`), not nav routes, so nothing can deep-link to a page yet.
- Untested: never built (no Android SDK in the container). Run `./gradlew test :app:assembleDebug :app:lintDebug`
  and check on the phone: header height matches the tab pill, tab labels collapse sensibly next to the actions on
  narrow screens, status bar spacing, Settings back gesture returns to the list.
