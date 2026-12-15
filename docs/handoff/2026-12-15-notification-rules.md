# Advanced go-live notification settings

- Settings › Notifications › *Advanced* (`ui/settings/NotificationRulesSection.kt`): All channels / Favorites only,
  the favorites list, a button to Android's page for the favorites' notification type, "Favorites break through
  quiet hours" (shown only with "No notifications"; "No checks" skips the check, so nothing can break through),
  categories that don't notify, and a 1/3/6 h repeat cooldown.
- Favorites are set on the channel screen's ⋮ menu (only when go-live notifications are on); the bell shows
  `NotificationsActive` for a favorite. Stored in the "notifications" DataStore (`favorites`, "id:login").
- The rules are one pure function, `notify/GoLiveFilter.kt` (unit-tested); `LiveCheckWorker` uses it and records
  when each channel was announced (`notified`, pruned after a day) for the cooldown.
- Favorites post to their own Android channel `go_live_favorites` (IMPORTANCE_HIGH) and are sorted first, so they
  are among the five single notifications when many channels go live at once.
- Category and title alerts (`StreamAlerts`) are unchanged: they still cover every channel in Favorites-only mode.
- Not checked on a device or with Gradle (the container can't build the app); GoLiveFilterTest passed with kotlinc.
