# Known problems the notes had left open

GitHub had no open issues, so the "left as is" parts of the notes here were checked against the code. Six were still real and are fixed.
Nothing ran on a phone.

- **Lurk on a channel taken off its list** (`BackgroundLurk.awaitUnpicked`, `LurkPlan.stillPicked`): each lurk watches the two lists and creator
  support. A lurk by turns needs the auto-lurk list, one for a streak either list. Drops lurks and the user's own don't depend on them.
- **`PlaybackResilience.retry`**: one restart at a time. A newer error, *Try again* or the network coming back cancels the one waiting.
- **`TranslateText`**: a chooser never fails when it is empty, so the app looks for a match first. That needs the `PROCESS_TEXT` entry in the
  manifest's `<queries>`.
- **Phone's chat log**: removals in a gap fill (`ChatEvent.Backfill`) are written too. A timeout from the past only hits what was sent before it. "Chat
  cleared" has no time in a gap fill, so it is still left out, as on screen.
- **Stream manager**: *Start streaming* and *Refund* ask first, like every other risky action.
- **Lint**: the permission check in `MultiViewService` was there, but lint couldn't follow it through `runCatching`.

## Already fixed by other work, though a note still lists it
Logins kept after "Continue without login"; days skipped in the chat log service; updates without a checksum; multi-view tiles without watched
minutes, banners or ad blocking; drops farming; OBS studio mode; most of `HANDOFF.md`'s "Open items".

## Still open
- A missed stream waiting for its save is dropped when the channel goes live again (`StreakWorker`; needs a second stored session per channel).
- A save that plays a past broadcast in the background sends no watched-minute report (the format isn't known).

## To check on a phone
- [ ] While a lurk plays, take its channel off the auto-lurk list: the notification goes, or names the next channel, within seconds.
- [ ] Stream manager › OBS › *Start streaming*, and *Refund* on a redemption: each asks, Cancel changes nothing.
- [ ] Hold a chat message › Translate, with and without Google Translate installed.
- [ ] Flight mode for a minute in a busy chat, then reopen the channel: removed messages are still marked as removed.
