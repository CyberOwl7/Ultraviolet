# Latency reads ~3 s high: breakdown in the debug report (investigation, not a fix yet)

- Report (tablet, aurateur): stats said 4.9 s, then 6.4 s; Twitch's web player said "Latency to broadcaster" 2.5 s
  and was slightly BEHIND Ultraviolet; Zxtra (Xtra fork, same Media3 offset minus device clock, no program-time
  drift correction; its skew correction only acts above 12 s) said ~2 s and was behind too. So Ultraviolet's real
  latency is <= ~2.5 s and its number is ~3 s too high. The catch-up / governor work off the same number.
- Suspect: ProgramTimeDrift (latency = Media3 offset - device clock ahead - drift). Logs show recurring lone
  "Program times jumped -1.0/-1.1 s" every 6-17 min (each adds ~1 s to the shown latency), plus +/- pairs around
  seamless reloads. Unproven: whether Media3 actually keeps those jumps in its offset (the drift model's premise),
  or the -1.1 jumps are artefacts (re-anchoring on a sequence gap, guessed prefetch durations, the held tail).
- This branch: LiveStats.rawOffsetMs and programDriftMs (printed in the debug report), and the jump log line now
  adds the total drift. Next report alongside Twitch's figure shows which term carries the extra ~3 s.
- Untested: not compiled here (no Android SDK).
