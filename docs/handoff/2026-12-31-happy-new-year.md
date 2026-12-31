# Happy New Year effect

Confetti, fireworks and a greeting for the first 12 seconds of a new year on the phone's clock (`ui/newyear`), the last thing
MainActivity draws.

- `NewYear`: when it plays, from the clock alone. Nothing is stored; rotating or opening the app within those seconds joins in
  where it is. `NewYearEffect` waits with one timer while the app is started, and starts over when the time or time zone is set.
- It only draws (no pointer input), so touches go through. `Modifier.videoPicture` marks every video (`VideoSurface`, multi-view
  tiles) and the effect is clipped out of them. In full screen it shows in the black bars; a picture that fills the screen shows nothing.
  A new kind of video view needs that modifier too.
- Animations switched off on the phone: only the greeting. Picture-in-picture: nothing. Dialogs and sheets lie over it.
- No setting for it. The greeting is translated by hand in every `values-*/strings.xml`.

Checked with a simulated midnight on made-up screens (portrait, landscape, light): no changed pixel in the picture, a tap reaches the row
below. Not run on a phone. To check there: set the date to Dec 31, 23:59, by hand (Twitch logins may complain about the wrong time
until it is set back), then watch midnight in portrait, full screen, the mini player and multi-view.
