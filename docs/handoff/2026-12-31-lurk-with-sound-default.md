# Lurk with sound when leaving the app

*Leaving the app without a window* (`PlayerUiPrefs.away`) is *Lurk with sound* unless chosen otherwise, for everyone who never set it. The
screen turning off follows it, and so does the multi-view. It saves data and battery (`2026-12-31-less-battery.md`).

- `StreamChoices.restriction(soundOnly)`: a lurk with sound the app switched on by itself keeps to the sound where audio only was chosen, or
  the network's quality or the data saver asks for it. Before, any lurk went to the lowest video, which is more data.
- Picture-in-picture is unchanged.

Not run on a phone. To check there:
- Screen off and on, also within a few seconds: no gap in the sound, the picture sharp again shortly after (it shows the lowest quality first).
- The multi-view changes quality on the running player, so its sound may stop for a moment on leaving and on coming back.
- Audio only, then leaving: stays audio only.
