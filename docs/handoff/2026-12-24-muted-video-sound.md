# Sound for muted videos, and which copies have no ads

Parts of past videos that Twitch muted play with their sound where Twitch still has it. How, what was measured and the limits:
`docs/muted-videos.md`. The ad side of the same question (Xtra+'s Swap, Swap+ and VAFT) is in `docs/ad-blocking.md`
("Measured on Twitch", "Compared with"): the app had all three already.

- **`MutedSoundDataSource`** sits between the network and everything that reads video files (`VideoDownloads.playbackDataSource`
  and `downloadUpstream`). It only acts on files named `N-muted` / `N-unmuted`. The cache keeps the muted file's address as its
  key, so a saved video plays the sound it was saved with.
- **`PartSound`** (core) swaps the sound of one file for another's without decoding. `PartSoundTest` builds small files itself
  (`FakeParts`) and reads them back without the app's code.
- **`MutedSound`** decides what to ask for. The order is `SoundSource.ALL`; the headers in `SoundSource.Asked` matter as much as
  the address (Twitch's servers remember a file separately for each).
- **`PlaybackResolver.backupPlayers`**: new order after measuring on Twitch. For visitors the popout player and a PlayStation come
  first; signed in, the Android app stays first and those two follow.
- The test container can reach Twitch now (`gql`, `usher`, `*.playlist.ttvnw.net` and three CloudFront hosts with videos), so
  ad behaviour can be measured signed out.

## Left
- Nothing ran on a phone, and nothing was measured with an account.
- Enhanced-broadcast videos: see the limits in `docs/muted-videos.md`.

## To check on a phone
- [ ] A past video with muted parts from a stream that ended a few hours ago (the seek bar on twitch.tv shows them in red):
      the parts have sound, and picture and sound stay in step at their edges.
- [ ] One from two days ago: mostly silent there, with "Twitch muted this part" for a moment and along with the controls.
- [ ] Seek into and out of such a part, and change the quality in one.
- [ ] Save a video soon after the stream, turn the network off, play a muted part.
- [ ] Settings › Playback › Past videos: switched off, muted parts are silent as before.
- [ ] Block ads on, logged out and logged in: breaks are still skipped.
