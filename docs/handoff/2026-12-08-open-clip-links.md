# Clip and video links from other apps open the player

- A twitch.tv/<channel>/clip/<slug> link from another app reached MainActivity, but only ChannelRoute has a deep
  link, so nothing matched and the app just opened. MainActivity.takeVideoLinks: ChatLinks.videoRoute(uri) → put in
  ExternalVideoLinks.pending and drop the intent's data (before sendWebPagesToBrowser); MainNav (AppNav) collects it
  and calls actions.openVideo, so it waits through a cold start or the login screen.
- Manifest: clips.twitch.tv added to the twitch.tv filter (unverified: the user allows it in App info › Open by
  default, a separate entry). ChatLinks also reads m.twitch.tv/clip/<slug> (test added).
- Untested on a device (not compiled here).
