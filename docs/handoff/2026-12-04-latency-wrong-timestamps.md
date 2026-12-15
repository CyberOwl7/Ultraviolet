# Latency: live-edge measurement without timable arrivals (Twitch's own timestamps off)

- Report (1.8.3, phone): latencyMs 34418 = rawOffsetMs, clockCorrection 0, programDriftMs 0 (Media3 agrees with
  Twitch's timestamps), timestampErrorMs null after ~100 s, bufferMs 3417, prefetch on, speed 1.15 (CatchingUp),
  a stall raised the target 2.5 → 3 s. The streamer had reconnected earlier: Twitch's program times themselves
  ~31 s behind. #118's fix needs timed arrivals (governor.edgeLagMs), but arrivalLagMs is null when a segment was
  "requested after its end" by those times (or > 10 s, rejected), so it never sampled and the raw 34 s stood.
- Fix: LiveSpeedControl.onEdgeLoad() for prefetch streams when a media segment took ≥ half its length to load
  (streamed as made = live edge, timestamps aside). sampleOffsetError uses governor.edgeLagMs(), else 500 ms
  (GUESSED_EDGE_LAG_MS) while edge loads are fresh (5 s); logged once per stream. Reset in forgetOffset().
- Not for non-prefetch streams: there a slow load means a slow connection, not the live edge.
- Untested: not compiled here (no Android SDK). Watch: a reconnected stream's reading vs Twitch's "Latency to
  broadcaster"; the log line "No segment arrivals to time"; timestampErrorMs should be ~31 s in such a report.
