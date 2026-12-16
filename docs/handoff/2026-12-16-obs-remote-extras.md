# OBS remote: studio mode, transitions, sources, replay buffer, volume

- `ObsClient`: GetStudioModeEnabled/SetStudioModeEnabled, Get/SetCurrentPreviewScene, TriggerStudioModeTransition,
  GetSceneTransitionList + GetCurrentSceneTransition (`ObsTransitions`), SetCurrentSceneTransition(+Duration, 50 ms-20 s),
  GetSceneItemList/SetSceneItemEnabled (`ObsSceneItem`, top of the Sources dock first), GetReplayBufferStatus (null =
  no replay buffer: OBS refuses the request) / Start / Stop / Save, Get/SetInputVolume in dB (`ObsInput.volumeDb`).
- Events: subscriptions now also Transitions (16), SceneItems (128), Ui (1024, studio mode). Parsed in
  `ObsClient.parseEvent`, tested in `ObsEventTest`.
- UI (`ObsTab`): studio mode switch; in studio mode scene buttons set the preview and "Confirm scene switches while
  live" asks before **Transition** instead. Sources list is the preview's in studio mode, else the program scene's.
  Volume slider -60..0 dB (OBS allows -100..+26), 0.5 dB steps; transition slider 50 ms..5 s in 50 ms steps. Both
  send once on release.
- Untested against a real OBS (shapes from obs-websocket 5.x's protocol.md). Still not done: scene item transforms,
  filters, audio monitoring, virtual camera, the replay buffer's length.
