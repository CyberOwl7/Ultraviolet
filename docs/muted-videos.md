# Sound for the muted parts of past videos

Twitch mutes stretches of past broadcasts and highlights in which its Audible Magic scan heard music. In a video's playlist
those 10 s parts are other files: `120-muted.ts` with silence in place of `120.ts` with the sound. The app looks for what is
left of the sound and plays the part with it (Settings › Playback › Past videos › **Restore muted sound**, on by default). It
does the same for videos saved on the phone, which then keep the sound for good.

## Where the sound still is
Measured on December 24 2026, signed out, on 16 videos with muted parts from 11 channels (up to 16 parts of each):

| The stream ended | Videos | Parts whose sound was there |
|---|---|---|
| up to 14 h ago | 5 | all |
| 37 to 54 h ago, on channels with spares (see 2) | 3 | all |
| 29 to 58 h ago, on others | 8 | none |

1. **The original, `120.ts`.** Twitch deletes it when it mutes the part, but its servers around the world (CloudFront) go on
   handing out what they remember, for half a day to a day. They remember each file separately for every combination of
   `Accept-Encoding` and `Origin` in the request, so a file nobody asked for in the same way is not there (403) although
   others get it. The website's viewers are the most: `Origin: https://www.twitch.tv` with `Accept-Encoding: gzip, deflate, br`
   finds by far the most. No `Origin` finds fewer, `Accept-Encoding: identity` (what Media3 sends by itself) mostly the
   sound-only files, `Origin: https://player.twitch.tv` nothing at all.
2. **The spare, `120-unmuted.ts`.** On some channels it stays (223 h was the oldest seen; the extension
   named below found it weeks later), in every quality; on most it isn't there.
3. **Another quality's original or spare.** All qualities of a stream are cut at the same moments, have the same times and,
   from 480p up, the very same sound. The sound-only file is about 270 KB for 10 s.

## What the app does (`core/twitch/.../playback/`, `app/.../playback/MutedSoundDataSource.kt`)
| Step | How |
|---|---|
| Which part | `MutedPart.of(url)`: any file named `N-muted` or `N-unmuted`. The player and the playlist know nothing of all this; the file that comes has the sound or it hasn't. |
| Asking | `SoundSource.ALL`, in this order: the playing quality's original and spare (played as they are), then the sound-only file, then 480p, 720p, 1080p and source. Files of several megabytes only on a network that isn't metered. |
| Not asking for nothing | `MutedSound` remembers which files are gone. What a video hasn't had for four parts is only asked for at every tenth part, because Twitch deletes in stretches. |
| Putting it together | `PartSound`: the sound packets of the other quality go into the silent file while that streams by, in place of its own. No decoding, no waiting for the whole file. MPEG-TS (`TsSound.kt`): the packets are put under the file's own packet ID and numbered on. Fragmented MP4 (`Mp4Sound.kt`): the file's own sound is taken off the list of tracks (`traf` renamed to `free`), and fragments with only the other sound go in between. |
| Safety | A sound that starts more than 0.1 s off isn't used. A file that isn't laid out as expected goes through unchanged. |
| Slow network | The other quality's file gets 6 s while watching (60 s while saving). After that the part plays in silence rather than stopping the picture. |
| Going on in the middle | A load that broke off goes on in the same file it began with, as the files differ in length. |
| Nothing left | The silent file, as before. "Twitch muted this part" shows at the bottom for 4 s and along with the controls. |

The twitch.tv login isn't sent with any of these requests; they go to the same servers the video itself comes from.

### Checked
With real files from Twitch, in both formats: the sound packets that come out are the original's, bit for bit, and the
picture is the silent file's. Media3's ExoPlayer (on Robolectric) played a stretch of five parts across the borders between
ordinary, original and put-together ones without a gap in the sound, started in the middle of one, and played a saved copy
with no network. `PartSoundTest` and `MutedSoundTest` have the rest: files that come in stretches of any length, times that
start over, files of another moment, damaged ones. In MP4 videos each quality's sound is encoded separately, 43 ms apart in what was measured; that isn't
audible as an echo, because only one of them plays, and it is within what lip sync tolerates.

## Limits
- Older videos on most channels: the sound is gone from Twitch, and no setting or script brings it back. Opening or saving a
  video within half a day of the stream is what helps.
- What is remembered differs by region. The numbers are from one place.
- Videos of enhanced broadcasts whose picture is MP4 and whose sound-only file is MPEG-TS can't be put together from that file;
  the other qualities still work.
- When the original disappears while a part is being loaded from it, the rest comes from the silent file at the same place in
  bytes, which is a little off in time. This takes a broken-off load in just that moment.

## Where the ideas come from
No code was copied from any of these.
- [Xtra+](https://github.com/razeNFR/XtraPlus) ("Recover muted VOD audio"): asks for `N-unmuted` and `N` in the playing quality.
- [vod-unmuter-extension](https://github.com/noahbds/vod-unmuter-extension): how long originals last, sound from other
  qualities.
- [twitch-vod-unmute](https://github.com/m1nuzz/twitch-vod-unmute), [twitch-dlp](https://github.com/DmitryScaletta/twitch-dlp):
  that the answer depends on `Accept-Encoding`.
