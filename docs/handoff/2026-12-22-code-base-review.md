# Review of the whole code base

14 findings, each checked against the code by reading and fixed. The app isn't buildable where this was written: the pull
request's test check is the compile check, and nothing ran on a phone.

## Fixed
- `PlaybackService.onTaskRemoved` clears `NowPlaying` (the process can live on with a lurk); `onDestroy` clears its stats.
- `StreakWorker.lurkStep` no longer marks a stream as reminded or re-checked when its lurk starts. `BackgroundLurk` sets
  "re-checked" once the lurk counted (`Session.recheck`). A stream whose lurk was stopped from the notification gets no
  reminder, as before.
- `WatchedStreams` (new) notes the streams watched in the app, for the player and the multi-view's tiles, from the time
  they played (`WatchReporter.credited`: Twitch's two channels only). It replaces the 10-minute wait in
  `ChannelChatViewModel`.
- `MultiStreams.playingLogins`: the tiles playing now. `BackgroundPlayer` takes them off the lanes; `userHas` knows them.
- `BackgroundPlayer.free()` can be below 0 (a stream opened over two lurks). `LurkPlan.slotFor` then names every lurk that
  has to end, or none when that wouldn't make room.
- `LiveChannelEvents.userPointsFeed` and `Drops.follow` ask for the web login's user ID until Twitch answers.
- `AutoLurkViewModel.setEnabled(false)` stops the running lurks. Creator support's lurk, if on, starts again at the next
  check, as after the menu's Stop.
- `MultiChatViewModel.send` runs moderator commands through `ChatCommandRouter`.
- `ChatLog` and `ModHistory` write in order (one queue), so a deletion can't overtake its message. `ChatLog` also keeps
  user and chat clears (the last 6 hours, as `ModHistory`).
- `StreamRedeems.settled` drops "sold out" when a freshly read list has the reward in stock.
- `Drops`: `announced` is separate from `tried`; a failed claim is tried again up to 5 times. `DropFarm` leaves a lurk
  alone when the session couldn't be read.
- `Whispers` keeps when a conversation was deleted and leaves out Twitch's history up to then.
- `ChatEmotes` and the multi-view's rooms retry a failed provider after about 2 minutes.

## Needs a device test
- Two channels in the multi-view with auto-lurk on: no background lurk starts; one starts after leaving the multi-view.
- A marked channel in a multi-view tile for 10 minutes: no reminder for that stream afterwards.
- Swipe the app away with a stream in the mini player while a lurk runs: the lurk goes on, and a second one may start.
- `/timeout` in the multi-view's chat box, in a channel you moderate and in one you don't.
- Delete a whisper conversation, close and reopen the window after a minute.

## Left as is
- Opening the multi-view over two running lurks doesn't end them; the user's streams are credited first.
- Deletions that arrive in a gap fill (`ChatEvent.Backfill`) reach the chat on screen, not the phone's log.
