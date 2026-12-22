# Second audit: raids end to end, and the changes since the first (#60 to #66)

Checked by reading: everything about raids (Hermes messages, banner, following, mini player, multi-view, stream manager,
chat commands and cards, the raid detector, Networking), then PRs #60 to #66, where nothing needed fixing beyond the
single channel lookup below.

## Fixed
- `NowPlaying.carryChoices`: a raid followed by itself hands lurk / audio only on to the raided channel (within a
  minute, once). "Go now" starts it normally: the user is there. `endAutoLurk` also clears a lurk still being handed on.
- `ChannelLiveEffects(mayFollow)`: false over `ChannelPageRoute`, `WebLoginRoute`, `ReloginRoute` (the page's WebView
  would be lost). The raid waits for the page to close, within `FOLLOW_WITHIN_MS`.
- `MultiStreams.withReplaced`: the raided channel is heard if only the raider was. `MultiViewModel` skips the own channel.
- `ui/stream/OwnRaid.kt`: the stream manager's pending raid comes from Hermes (`raid.<own id>`) too, not only from its own
  button. Needs Settings › Live events; without it, as before.
- `LiveStreamEvents.raids`: the raid's start is moved to the phone's clock (`ServerClock`, known once a stream played).
- `ChannelModViewModel`: raids by category (Shared Chat's `shared_chat_raid`); `lockdown` reads the chat modes first when
  they aren't loaded and ignores a second tap.
- `ChannelDirectory.userOnceReachable`: for what listens as long as its screen is open. One failed lookup used to leave
  raids, banners, points, drops, mod tools or a tile's info off until the channel was opened again.

## Untested on a device
- Following a raid while lurking (muted, lowest quality, no burst of sound), from the mini player and in PiP.
- The stream manager's raid card for a raid started with `/raid` or on twitch.tv, and that it goes on cancel.
- `raid_cancel_v2` was still never seen live.

## Open (features, not done without being asked)
- **Viewers aren't counted in raids:** twitch.tv sends a `JoinRaid` request for each viewer going along; the app only opens
  the raided channel. So the viewer isn't in the raid's count and gets no channel points for it.
- Following a raid needs the app on screen (or PiP): in the background it is held for a minute, then dropped.
- No raid banner in landscape with the chat hidden, in PiP, in the mini player or in the multi-view.
- The raid card in chat (incoming) doesn't open the raider's channel; the banner is gone two minutes after the raid went.
