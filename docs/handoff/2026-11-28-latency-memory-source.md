# Latency memory per channel: one streamer's trouble no longer raises the next channels (LatencyMemory)

- Report: with "Adapt to connection", a streamer with stalls / rising latency raised the target (Arrivals, Stall),
  LatencyMemory kept that level per network for 30 min, and every next channel started there ("Remembered"),
  stepping down one notch per clean period (~15+ min from 3.5 s to 1.5 s): felt like "until the app is closed".
- Cause: a raise can't tell the viewer's connection from the streamer's upload; late segments look the same.
- Decision: LatencyMemory keeps levels per channel (login = mediaId) within network + mode. A channel opened again
  starts from its own level; another one only from the lowest level of >= 2 other channels (trouble on every channel
  = the connection; the lowest = what the connection itself needed), else from the governor's normal start. Up to 8
  channels per network/mode, 30 min each, as before. Tiles still don't use the memory.
- Rejected: telling the cause apart by throughput: paced live-edge downloads slow down with the streamer's upload, so
  LiveBandwidth reads a source hiccup as a slow connection too (would misattribute exactly this case). Ignoring the
  memory on a new channel altogether: loses real learning about a bad connection.
- Cost: on a genuinely slow connection the first switch to a new channel starts fresh (one or two raises again);
  from the third channel on, the confirmed level carries over.
- Untested: not compiled here (no Android SDK); LatencyMemoryTest added, not run. Check the debug log on a channel
  switch: "Remembered" only with a level shown by two other channels.
