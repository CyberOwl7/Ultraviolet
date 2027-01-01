# Seamless switch to lurk and between qualities

Lurk on or off, a quality picked by hand, a limit and a tile's size no longer interrupt the sound. Nothing ran on a phone.

## Why there was a gap
- **Lurk** reloaded the stream in a second player that took over in step. The old one's sound stops at once, the new one's audio output
  takes a moment to start.
- **A picked quality, a limit, the multi-view:** to Media3 each is another set of tracks, for which it empties the whole buffer
  and loads again. (The old comment said this happened without a reload; it didn't.)

## What changed
- `playback/SteadyTrackSelector.kt`: always hands Media3 all the qualities as one set, which never changes, and tells its own adaptive
  selection which ones may be loaded now. Which ones those are is still Media3's decision from the same parameters. The next
  segment comes in the new quality. Going up, what is buffered further ahead in the lower quality is loaded again, where there is time.
  Used by the main player and the multi-view tiles, not by past videos (their buffer is long, so a change would take too long).
- Lurk is `QualityLimits.lowest` (force lowest bitrate) instead of a restricted master playlist. It wins over a quality picked by hand, which
  is back when lurk ends. The quality menu shows only the lowest one while lurking, as before.
- `LowLatencyPlaylist.markIndependentSegments`: Twitch's playlists don't say that each segment starts with a keyframe. Without that Media3
  loads a segment twice on a change, and can't change at all with a short buffer.
- H.265 and H.264 qualities count as one ladder, so lurk reaches the lowest one on streams whose top quality is H.265.

## Measured
Real ExoPlayer, pretend live stream with four qualities, stand-in decoders (`player-harness/quality/`): four changes waited 129 to 202 ms each
before, and the sound was reset each time. Now none waits and the sound is never reset, at 3.5, 7 and 16 s behind live and with an H.265 top
quality. The picture follows after what is buffered: 3 to 7 s going down, 3 to 5 s going up.

## Left
- Audio only on or off, a refresh and ad copies still use the second player. Starting its sound early, in step and silent, and then
  cross-fading would close that gap; it can't be tried without a phone (Robolectric's audio output doesn't run).

## To check on a phone
- Play with sound, turn the screen off and on, also quickly: no break in the sound. The picture is sharp again within about 5 s.
- The same with the lurk button (muted lurk: the sound comes back at once), and by leaving the multi-view.
- Pick qualities by hand, also on a stream with H.265: a short hitch of the picture at the change is possible there, the sound goes on.
