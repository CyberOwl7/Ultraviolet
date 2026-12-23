# Smoother ad breaks

Ad breaks play on from an ad-free copy without a repeat, a hole or more distance to live; with no such copy they go on
from the stream's recording. `docs/ad-blocking.md` has how it works, the sources and what was measured. Every test ran,
and the real ExoPlayer played pretend broadcasts with ads (Robolectric, in real time). Nothing has met Twitch or a phone.

- **`AdSplicer`** (core) replaces the filling of ad slots by time. It keeps state by playlist URL, so the same playlist can be
  read by two players. A segment that was given keeps its number and time for good; if you touch it, run
  `AdSplicerTest` (random broadcasts from `FakeBroadcast`, core's test fixtures, which the app's tests use too).
- **`AdBlocker.numbering`**: whoever remembers segments by number (`PlaylistTail`) has to start over when it changes.
- **`AdBlocker.keepSession(url)`** before loading a URL again: every load of a master playlist is a new session at Twitch with
  new ads. A refresh and an error still get a new one on purpose.
- **`RecordingStreams`**: the video being recorded (`status: RECORDING`), asked for at usher's `/vod/`, not `/vod/v2/`. Only used once
  no live copy is clean, and then until the break is over. `AdBreak.recording` says so: the latency is unknown then, speed is
  held at 1x (`LiveSpeedControl.hold`), and neither the stall watchdog nor `LiveRecovery` acts.
- **Main stream as `embed` without a device ID**: fewer ads at the start. Refused by Twitch, it is asked as `popout` as before.
- **Ad segments are no longer fetched** in the background, and no ad event is sent for a blocked ad: that would report ads as
  seen that weren't. The honest ways to support a channel were there already: Support mode, its button in the note, subs and Bits.
- **Watch time**: `WatchReporter` is unchanged and counts whenever the picture moves. In the player runs that was every second of
  a break filled from a copy (64 of 64) or the recording (54 of 54).
- **Past broadcasts**: `VideoPlaybackResolver.withoutAds`, only for `/v1/vod/` playlists and only after Twitch let the viewer in.

## Left
- A video saved for offline still gets the playlists Twitch sent, ads included if it built some in.
- After the recording, the last 20 s or so before live are skipped.
- `:app:lintDebug` has two errors that were there before (`MultiViewService`, `WatchStatsDialog`).

## To check on a phone (Block ads on)
- [ ] Open a few big channels: they start without a wait, and in the same quality as before.
- [ ] Sit through a mid-roll: no stop, no repeated or missing words, no pop; Latency in the info boxes stays about the same.
- [ ] The controls during a break say "Ad break skipped" and from where.
- [ ] A break that goes on from the recording: the picture jumps back about 20 s, plays, and is at live again soon after.
- [ ] A break with nothing to play: one small line at the bottom edge, also in the mini player and a multi-view tile.
- [ ] Watch streak, drops and channel points go on through a break as they do otherwise.
- [ ] A subscribed channel still says "Ad-free: subscribed".
- [ ] A past broadcast plays, seeks, and its chat replay is in step.
