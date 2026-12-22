# Auto-lurk on by default (2026-12-22)

Auto-lurk is on until turned off, channels can be picked by holding them on Following, and a lurk survives network gaps.

- `streaks/AutoLurk.kt`: a missing `enabled` now reads as on; a stored "off" is kept. It lurks the watch streak list and
  the auto-lurk list only, so nothing plays before a channel is picked. People who had only streak reminders and never
  touched the switch now get those channels lurked too (Wi-Fi only by default).
- `ui/settings/LurkSetup.kt`: the one place that asks for notifications and the battery exemption. After a pick
  (`added`) the exemption is explained once (`exemption_asked`); starting by hand (`start`) explains it every time it is
  missing. Hosted by `FollowDialogs` (card menus), the channel's points bar and streak sheet, the home menu, Settings.
- `streaks/LurkRetry.kt`: when a lurk retries, reloads or gives up. The lurk's player uses `ResilientLoadErrorPolicy`, so
  a network gap isn't an error at all. A failed start or an unfinished streak lurk caused by the connection doesn't
  bar the stream for 30 minutes any more.
- `BackgroundLurk.userHas`: the check no longer lurks the channel open in the app. It used to start it, end it a second
  later and run again at once, until the stream counted.

Untested on a device: the permission questions on Android 13+, and a lurk across a Wi-Fi to mobile switch.
Open: taking a channel off the list doesn't end a lurk already playing there; it plays its time out.
