# Channel page, video/clip player, chat replay (claude/chat-replay, PR #126; folds in the closed #124 and #125)

- Version left at 1.7.0-beta.15 (three bumps from the stack) so it stays above the beta.15 test build on the
  user's phone; going back to .13 would block installing over it.
- Channel page (ui/profile): Helix user/stream + website GQL `user(login, lookupType: ALL)` (banner, followers,
  lastBroadcast, socials, panels without extensions, team; anonymous unless a twitch.tv login exists), Helix
  schedule/getVideos/getChannelClips. Rule everywhere: live → stream, offline → page (rows, activity, search tap and
  Enter, user card, stream avatar, "stream ended", chat channel links). Deep links, notifications, raids → stream.
  Channel menus have one native "Channel page" item; the web ChannelPageScreen stays for signed-in jobs.
- Suggestions tab: SideNav persisted query (Xtra's hash), the "similar" shelf (Twitch's own, live only; not the
  streamer's curated "Suggested Channels" list, which the user didn't want). It was empty until the request
  sent X-Device-Id like Xtra (now works on the device). If it empties again, remove the tab (the user is fine).
- Player: own ExoPlayer per screen (VideoPlayerViewModel), not PlaybackService (its live-only work would fight a
  VOD): no background audio or media notification; ON_STOP pauses outside PiP. Opening a video stops the live
  stream (AppActions.stopStream), also when a chat clip card or link is tapped mid-stream (user tested, happy).
- Playback (core VideoPlaybackResolver, as Xtra): PlaybackAccessToken isVod → usher /vod/v2; 403 → sub-only;
  clips via VideoAccessToken_Clip → MP4 per quality. Login first, anonymous if refused; written-out query on an
  unknown hash. Resume: VideoPositions (300 newest, not the first/last 30 s). Seek/volume bars are the slim
  state-based Slider like PlayerBox's (Material's default track is thick).
- Chat replay: ViewerGql.videoComments (Xtra's VideoComments, written out); ChatReplayController polls the position
  every 300 ms; jump back > 2 s or forward > 30 s re-reads; next page when < 20 ahead; ChatList + plain ChatDecor.
  Clips have none. An integrity demand shows "not available" (Try again); no integrity grab.
- Chat links: ChatLinks.Handler is provided again inside MainNav with openVideo/openChannel. Clip/video links open
  VideoRoute with only the ID (+ `?t=`); the VM looks up title/channel (ViewerGql.videoDetails) and the replay waits
  for its login. Channel links check live via ChannelLinkViewModel; unknown → stream.
- "Open in browser" opened the stream in this app: now opens m.twitch.tv (www redirects to m on a phone and the
  browser handed that to the app). Works on the user's device.

Tested by the user on a device (debug build from this branch): all of the above. Not tried: sub-only videos with a
subscribed login, long panel images, guests.
