# Integrity grab page attached out of sight; what's left of the integrity gap

- `IntegrityGrabber.load` attaches its WebView to `ForegroundActivity`'s decor view (alpha 0, moved off screen,
  1280x720, not focusable or announced), as `BonusClaimer` does, and removes it before `destroy()`. Without an
  activity on screen it runs unattached as before. The debug log says which ("Grab page attached out of sight").
- Why: an unattached WebView's timers are throttled by Chromium; whether Twitch's integrity script finishes in the
  12 s timeout unattached was the open question from 2026-11-29.
- State of the integrity gap (code check 2026-12-16): the automatic grab (on by default) already feeds follows,
  unfollows, bonus claims, redeems, drop claims and whisper history (`withIntegrity`), with Twitch's own page as the
  fallback. What can't be done: computing the token in the app (Twitch's script and its device attestation only
  run in Twitch's page), so every path still depends on that page. Untested on a device: whether grabbed tokens
  are accepted for the mutations (only the opt-in copied token was confirmed, 2026-11-29).
