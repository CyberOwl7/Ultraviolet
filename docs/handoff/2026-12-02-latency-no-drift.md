# Latency: no program-time drift; Media3's offset corrected from the live edge (LiveSpeedControl)

- Proof (debug report, tablet, 1.7.0-beta.4, #113's breakdown): latencyMs 6960 = rawOffsetMs 3710 - clock 1600 -
  programDriftMs (-4850). The stream was at ~2.1 s (raw - clock): ahead of the user's other device; Twitch's web
  player had read 2.5 s in an earlier comparison. Log: "Program times jumped -1.4 s ... (-4.6 s in all)", the total
  grown over the session (only jumps of 1 s+ are logged). A tester's 120 s near live: same, larger.
- Second report, same session: latencyMs 10681 = raw 3930 - clock 1600 - drift (-8351), real ~2.3 s (ahead of the
  phone in the video); drift total -4.6 → -8.5 s in 3 min with only two ~1 s jumps logged (smaller ones add up
  unlogged), target pushed to 4.5 s by repeated stalls.
- So Media3's live offset already follows Twitch's program-time jumps (it re-reads each playlist's program time);
  ProgramTimeDrift's premise (Media3 only times by durations within a discontinuity) doesn't hold, and subtracting
  the drift counted the jumps twice. latencyMs = raw - clock; aheadMs (seek target) = clock only (it had the drift
  too: "jump to live" landed that much closer to live, then stalled).
- Third report (21:01, same tablet): shown 43.4 s = raw 25.2 - clock 2.0 + 20.2 drift, stream really ~3 s (next
  to the phone), "jump to live" stopping around 30 s. So Media3's raw offset is thrown off too at times (here by
  about the jumps' total), not reliably either way: no fixed rule on the drift fits all three reports.
- Fix 2: offsetErrorMs = median over 15 s of (raw - (buffered + edgeLag)); edgeLag = the governor's median arrival
  delay, each segment by its own program time (ProgramTimeDrift.ends, chained within one playlist: jumps can't add
  up). Sampled only with an arrival in the last 5 s (data coming in at the live edge; after a gap the buffer holds
  old video) and 300 ms+ buffered. latencyMs = raw - offsetErrorMs and aheadMs = offsetErrorMs (seek target, Media3's
  target offset), the clock error until there are 5 samples; reset per stream. Logged when off by 1.5 s+;
  LiveStats.timestampErrorMs (debug report). forgetOffset() also on a stream-copy switch (ad breaks: other timeline;
  no samples during the break, so clock only there, as before).
- Watch: the reading vs Twitch's "Latency to broadcaster"; for streams without prefetch there's no edgeLag (clock
  only, as before).
- Kept: ProgramTimeDrift still fed (debug report programDriftMs, the jump log line) and for arrivalLagMs (Twitch's
  own segment end times, unaffected). Could be deleted later once reports agree.
- Untested: not compiled here (no Android SDK). Watch: readings vs Twitch's "Latency to broadcaster".
