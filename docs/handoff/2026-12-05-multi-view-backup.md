# Multi-view: backup streams during ad breaks

- Each tile gets its own AdBlocker (constructed by hand, not the @Singleton) with its own BackupStreams
  (forgetOthers would otherwise make tiles evict each other's copies). The tile's playlist rewrite now calls
  ads.process() (masters too: it records the qualities), then adds the low-latency tail as before.
- seamlessSwitching = false for tiles (no second player): a backup in another quality is spliced into the slots,
  as on low-RAM phones. When splicing can't line up (ads without times, misaligned twice) AdBlocker emits a switch:
  the tile plays that copy outright (setMediaItem, a short rebuffer) and back to the stream after; restarts are
  handled as PlaybackService does (immediate, or after 4 s if stuck).
- Policy: Settings › Block ads + Keep playing during ads (combined), applied to every tile. Tiles now resolve
  streams with StreamSource (the twitch.tv login's token first, proxy if set), like the single stream: a
  subscriber's/Turbo user's tiles are ad-free, and setAdFree gets the real answer (no backup prepared then).
- Hermes `commercial` per tile (LiveStreamEvents.playback, in followInfo) → breakAnnounced: the backup search
  starts when the broadcaster runs a break, before ads reach the playlist. Copy switches call speed.forgetOffset().
- UI: adBreak (cut, no backup) keeps #143's notice; onBackup shows "Ad break skipped · backup stream <quality>".
- AdBlocker.close(): reset + cancel its scope, for per-tile instances (released with the tile).
- Untested on a device (not compiled here).
