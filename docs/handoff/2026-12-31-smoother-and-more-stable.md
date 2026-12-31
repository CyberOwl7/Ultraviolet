# Smoother and more stable

A whole-app pass for crashes and wasted work, after those of December 23 (`2026-12-23-faster-app.md`, `2026-12-23-smoother-transitions.md`).
What the app does is unchanged. The crashes were found by reading the code, not from reports. Nothing ran on a phone.

## What changed
- **A failed background job no longer closes the app.** Only the app-wide scope caught what nothing else did; the roughly 80 view models, the services
  and the buttons that save something didn't. A setting written while the phone is full was enough. `background/SafeScopes.kt` has the shared
  handler (`keepRunning`), `safeScope` and `screenScope`; `ui/common/SafeScope.kt` has `rememberSafeScope`. The failure goes to the debug log.
  Running out of memory and other `Error`s still crash, with their report. `SafeScopesTest` fails when a view model is added without it.
- **No more doubles in lists.** Compose crashes when two rows have one key. Twitch's pages overlap when their order changes in between:
  `allPages` (Helix), Shouts, the chat replay and a profile's videos and clips now keep each item once.
- **Chat messages without an ID** get a key of their own (`ChatLine.Message.key`); two of them shared one.
- **Chat rows.** Each new row was composed twice, because the swipe distance read the row's width, and each one composed its closed menu.
  Both are gone. 50 new messages in the real app against the pretend Twitch: 5,684 composable calls before, 4,939 after.
- **Baseline profile:** the packages added since it was written (event bars, moderation, multi-view and more).

## Looked at and left
- Idle screens (Following, Browse, a channel with a quiet chat) recompose nothing in ten seconds. That was without a real player, so the
  figures that change every second while a stream plays weren't counted.
- 361 model classes count as unstable for Compose; they are compared by identity, and the counts show no wasted row because of it.
- What is created at the app's start: only a trace on a phone can tell whether moving any of it helps.

## To check on a phone
- [ ] A busy chat: scroll fast, long-press a message (the menu opens and fades out), swipe one to reply.
- [ ] Settings, channel groups, reminders and whispers still save and send.
- [ ] A past video: chat runs along, also after jumping back and forth.
- [ ] The first opening of a channel and of multi-view after the update.
