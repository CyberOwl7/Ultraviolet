# Following in your order, catching up with clips, buttons on live notifications

Three of the ideas picked on Dec 24: sort, filter and group Following; the best clips since a channel was last watched; Lurk,
Listen and Multi-view on go-live notifications, with the streamer's picture.

## Following
- `ui/home/FollowingView.kt` (pure, tested) turns the feed into what is shown. The order and grouping are kept
  (`HomePrefs.followingOrder`); the filter isn't, so no channel stays hidden because of a filter set days ago. The defaults are the page as
  it was. The buttons and the sheet are in `ui/home/FollowingControls.kt`.
- Groups: `channels/ChannelGroups.kt` (DataStore `channel_groups`, in backups), by channel ID, so followed and saved channels alike. The
  dialogs are in `ui/follow/ChannelGroupsDialogs.kt`. Under headers, a channel in several groups shows up under the first only.

## Catch up
- `clips/CatchUp.kt` (pure, tested) picks: 3 clips a channel, 5 after more than 3 days away, most viewed first, each moment once
  (same past broadcast and overlapping `vod_offset`, else made within a minute). At most 14 days back; 7 for a channel whose
  last visit isn't known, which is every channel right after the update.
- "Last watched" (`LastWatchedLog` in `clips/CatchUpStore.kt`): 3 minutes in the player, mini player or a multi-view tile. Background lurks and
  lurk mode without sound don't count. It follows the watch stats' switch and is cleared with them.
- Requests: one Helix `GET /clips` per channel, 30 channels at a time, 6 at once, only when the page is opened or more is tapped.
  Needs a login, so guests don't see the button.
- `ui/video/ClipQueue.kt` hands the list to the video player, which plays clip after clip; the next one's files are looked up ahead.
  A queue isn't kept: after Android ended the app, the player has only the clip it was opened with. A clip counts as seen at its end, or
  when left past its half.
- Helix: with `started_at` and no `ended_at` the answer stops a week after the start. `getChannelClips` now sends the end itself, which
  also fixes the "30 days" choice on a channel's page.

## Live notifications
- `notify/LiveActions.kt`: the buttons and what they do; `notify/StreamNotifications.kt`: the look, for go-live, category and title alerts. What
  happened is said on the same notification; it goes when the lurk's or the player's own one takes over.
- The work must be under way within the ~30 s Android allows for starting playback from a tapped notification: 25 s limit.
- Listen (`playback/BackgroundListen.kt`) starts the app's own player, sound only, so the mini player has it when the app is opened.
- Lurk (`BackgroundLurk.startByUser`): works without auto-lurk being on, ends with the stream or after 12 hours. It takes the place
  of an automatic lurk, never of another one started by hand, and is refused when the user watches two streams already.
- A recovered notification builder changes the notification it is given, and keeps the old buttons when given none: hence the copy
  and `actions = null` in `LiveActions.say`.

## Tested
Unit tests; all screens drawn with made-up channels, the notifications' texts and buttons, and the player going through five clips (one of
them deleted) on a simulated phone (Robolectric). **Nothing ran on a real phone or with a real account.**

## To check on a phone
- [ ] Following: sort by "Just started", pick a category, search, make a group, put the page under group headers. Restart: the order is kept, the filter is gone.
- [ ] Catch up: clips play one after another, also in full screen; back in the list the played ones are marked.
- [ ] A go-live notification: the picture, and each button with the app closed and the phone locked. Listen should start within a few seconds.
- [ ] Lurk from a notification, then open the app; then Stop in the lurk's notification.
- [ ] Multi-view from two notifications, then tap one: both streams are there.
