# Opening a channel from a channel screen (raid follow, "Go now") stayed put (AppNav.navigateToChannel)

- Report: watching aurateur with Settings › Live events › Follow raids on, the raid went and neither the automatic
  follow nor "Go now" changed channel. Debug log 21:34:57: "Raid went (922 viewers)", then the target's stream
  resolved ("not subscribed", "Stream found ... started early" = host.warm), then aurateur went offline and playback
  stopped. So the raid was heard and the follow fired; the navigation did nothing visible.
- Cause: AppActions.openChannel used nav.navigate(ChannelRoute(login)) { launchSingleTop = true }. With a channel
  screen on top that's the same destination (type-safe routes compare the destination, not the login), so Navigation
  kept the top entry (same entry id, new arguments). ChannelScreenStores keys the view model store by entry id, so the
  old channel's view models stayed and the screen stayed on it. Broke every channel-to-channel open from a channel
  screen (raids, channels opened from chat), since the first version.
- Fix: navigateToChannel pushes a new ChannelRoute entry unless the top is already that channel's screen (still no
  duplicate on a double tap). Used by actions.openChannel, openChannel(nav, login) (mini player, PiP) and multi-view.
- Raids replace the raider (user's call): AppActions.followRaid(login, from), used by the automatic follow and "Go
  now", navigates with popUpTo<ChannelRoute> { inclusive = true } when the raider's screen is on top, so back goes to
  whatever was before it (the Following page, usually) instead of the offline raider. Other channel-to-channel opens
  (from chat) still stack, so back returns to the channel you were on.
- Untested: not compiled here (no Android SDK).
