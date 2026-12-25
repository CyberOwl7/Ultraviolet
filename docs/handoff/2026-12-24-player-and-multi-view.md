# Switching streams in the player, volume per channel, multi-view groups and lining up

## Volume and quality per channel
- **`StreamLevel`** (`playback/`) is what the volume slider sets: 0.05 to 3. ExoPlayer's own volume ends at 1, so what is over 100%
  is a gain in `SyncedAudioSink`, followed by `BoostLimiter`. Set volume through `StreamLevel.hear` / `follow` / `toggleMute`,
  never `player.volume` directly, or the boost and the mute get out of step. `follow` keeps a mute.
- **`ChannelPlayback`** (`channels/`, own store `channel_playback`, 500 channels, in backups) holds volume and quality by login.
  Quality is kept per network. Audio-only as the network's default and the data saver win over a channel's quality.
  Audio only and lurk are not remembered on purpose. Multi-view tiles use a channel's volume, not its quality.
- `SyncedRenderersFactory(live = false)` is for past videos: boost, but no speed handling and no Night mode, as before.

## Switching streams
- **`StreamSwitcher.kt`** (`ui/channel/`): a sheet in portrait, a panel inside `PlayerBox` in landscape. Guests see saved
  channels and no category section.
- Fullscreen survives the switch because `FullscreenSystemBars` counts the screens that want it. Both screens are up for a moment.

## Multi-view
- Groups are `MultiGroup(name, setup)` in `MultiStreams`; `MultiViewSetup` got `linedUp` and `delays`.
- **`StreamLineUp`** (core) turns each tile's own target into a common one plus the tile's delay. It only makes streams later,
  never earlier than their own target. `LineUpJumps` seeks for a gap that is too large to close by speed, once per change.
  The result goes to `LiveSpeedControl.lineUpMs`; null gives the tile its own target back.
- Lining up goes by the broadcast's own clock. Streamers have different delays before Twitch gets the picture, so − and + remain
  necessary. Matching by sound could find that difference by itself; not built.

## Checked in the container
- With two real players on a simulated broadcast (2 s and 6 s behind live): lined up, they were within 0.15 s of each other two seconds
  after the jump and stayed there; 1.5 s later and 1.5 s earlier landed equally close; switched off, each went back to its own target.
  No stall besides the jump itself (under 0.1 s).
- The new screens were drawn at 360 and 412 dp and in landscape. The contents of the open ⋮ menus can't be drawn there.

## Left
- Nothing ran on a phone, and the boost was not heard by anyone.

## To check on a phone
- [ ] A quiet stream at 200 to 300%: louder, no crackling, also over Bluetooth. Mute and unmute from the player and the notification.
- [ ] Set volume and quality on two channels, go back and forth, close the app: each keeps its own. Wi-Fi and mobile data apart.
- [ ] Lurk and leave lurk on a channel with a boosted volume: the volume comes back.
- [ ] Fullscreen: open the list, pick another stream. Fullscreen stays, and leaving it afterwards shows the bars again.
- [ ] Let a stream end in fullscreen: the list opens.
- [ ] Multi-view: save a group, empty the multi-view, open the group. Delete one and undo.
- [ ] Two streams of the same event: line up, then − and + until they match. It holds for ten minutes and after an ad break.
- [ ] The ⋮ menus of the multi-view and of a tile, in portrait and landscape.
- [ ] Settings › Playback › Volume: the slider, the switch, and forgetting what was saved.
