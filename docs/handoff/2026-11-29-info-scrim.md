# Landscape info overlay: one top scrim, fade only (StreamInfoOverlay, PlayerBox)

- Report (screenshot, phone landscape, white video): lighter behind the controls' top row, then a darker band with a
  hard edge under it. Cause: PlayerBox's TOP_SCRIM (0.7 to clear over 45% of the height) plus the info overlay's own
  scrim, which started below the top row and stacked on the already-faded TOP_SCRIM.
- Fix: while the info overlay is shown (landscape, ChannelScreen only), PlayerBox leaves out TOP_SCRIM. The overlay's
  scrim starts at the very top (behind the top row; the buttons are drawn above it) at 0.7, eases to 0.5 behind the
  info and fades out under the tags, so its height follows the info.
- Motion (user's call): the info and its scrim only fade with the controls (same timings as PlayerBox's fade); the
  slide down on show / up on hide and the `top` move (0 to 48 dp) are gone, the info always sits below the row.
- Options offered and not chosen: extend the info scrim up (top too dark, two scrims stacked), fade in its top edge
  (still a darker smudge), no scrim with text shadows only (title unreadable on bright video).
- Untested: not compiled here (no Android SDK). Worth checking readability of the title on very bright video, as it
  now sits on 0.5 to 0.6 black alone (before, about 0.6 to 0.8 combined); raise the 0.55 stop if it's too light.
