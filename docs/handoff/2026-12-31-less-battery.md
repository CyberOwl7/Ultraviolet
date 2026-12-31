# Less battery

A pass over what runs while nobody looks: the players, background lurks, polling, workers, the screen. Nothing ran on a phone, so
there is no battery figure, only counts of the work done.

## What changed
- **No decoding of an unseen picture** (`playback/UnseenVideo.kt`). Without a surface Media3 goes on decoding every frame into a
  surface of its own. `RestingVideoRenderer` lets the decoder go 15 s after the surface went (a change of screens is shorter, so
  the mini player hand-over keeps it) and skips along to the newest keyframe, so the player still counts as playing. A
  returning surface starts the decoder at once. Paused, it keeps the decoder: the frame to show again may be gone from the buffer.
  Used by the main player, multi-view tiles and the video player through `SyncedRenderersFactory`.
- **Background lurks and saves** (`mutedPlayer`) never decode a picture, and `SilentTrackSelector` leaves the muted sound out, which
  kept the audio output awake. A stream that is only sound keeps it.
- **No metadata renderer:** nothing here reads the stream's ID3 tags, and that renderer alone woke the player's loop every 10 ms.
  Whoever wants `Player.Listener.onMetadata` has to bring it back (`RestingRenderersFactory.buildMetadataRenderers`).
- **The screen may go dark** in the multi-view once no stream plays, and with audio only outside the channel screen.
- **Dropped frames** are not counted while the picture is out of sight, nor in the first 3 s back.

What loads from the network is the same as before.

## Measured
Real ExoPlayer in the container (Robolectric, stand-in decoders, a pretend live stream), old against new:

| | Loop turns a second | Frames decoded a second |
|---|---|---|
| Background lurk | 146 → 2 | 30 → 0 |
| Main player without a surface | 149 → 8 | 30 → 0 |
| Main player with its picture shown | about the same | the same |

Playback went on without a stall, and loaded as many segments. The first frame came 37 ms after the surface returned; a real
decoder takes longer to start. The sound was a stand-in that asks for a turn every 125 ms, because Robolectric's audio output
doesn't advance.

## Looked at and left
- Chat, stream info, statistics, events and the workers already stop or slow down out of sight.
- *Keep playing* out of sight still loads the quality you watch in. Changing it on the spot empties the buffer. *Lurk with sound*
  (Settings › Picture-in-picture & background) already plays the lowest quality with sound; making that the default is a choice about behavior.
- Media3's experimental video scheduling, the wake and Wi-Fi locks.

## To check on a phone
- Turn the screen off for over 15 s while a stream plays, then on: sound without a break, picture back quickly, no lasting black.
- The same from the background, from lurking, and in the multi-view and a past video.
- Channel screen to mini player and back, picture-in-picture: no new black moment.
- A background lurk still counts for a watch streak and for drops.
- Multi-view after its streams end: the screen goes dark by itself.
