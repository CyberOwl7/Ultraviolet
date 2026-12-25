# A failed lurk is tried again sooner while its streak is still to keep

- `streaks/FailedStreams.kt` holds the pauses: 5, 10, then 30 minutes for a streak still to keep, 30 for anything else (turns, drops,
  a stream that is over, a lurk that ran out of time without an error, Android refusing the playback). Ten minutes played starts the count over.
- The check that runs right after a lurk ends still finds the stream paused, and the regular check can be 15 minutes away. So
  `BackgroundLurk.pause` sets an alarm for the end of the pause (`LurkRetryReceiver`), which runs `StreakWorker`. It is an alarm rather than
  delayed work because that doesn't wake a sleeping phone. It is inexact, so Android may run it somewhat late; no permission is needed.
- The alarm carries the number of failures, so an app restarted in between doesn't begin at 5 minutes again.
- Quiet hours, battery and Wi-Fi rules are unchanged: the alarm only starts a check, which applies them.

## To check on a phone
- [ ] With the screen off, a lurk that fails on a streak channel is tried again after about 5 minutes (Settings › Debug shows "trying that
  stream again in 5 min").
