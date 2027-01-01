# Changelog

All notable changes to Ultraviolet. Newest first.

**Branches don't edit this file.** Each branch writes its changes to its own fragment, `changelog.d/<branch>.md`
(`node scripts/changelog.js new`); see `changelog.d/README.md`. The fragments are folded in here on `main` when a
version is released (`node scripts/changelog.js release`).

## [Unreleased]

## [1.9.55] – 2027-01-01

### Changed
- **No more gap in the sound when the app starts or stops lurking**, by itself or with the lurk button. The stream goes on in the same
  player and only the next part of it loads in the other quality, so the picture changes a few seconds later than before.
- The same goes for picking another quality, for quality limits, and for the multi-view when you leave the app or change the layout.

### Fixed
- The debug report no longer names a channel when multi-view lines its streams up.

## [1.9.54] – 2026-12-31

### Added
- **Happy New Year:** when the phone's clock reaches a new year while the app is open, confetti, fireworks and a greeting play for
  12 seconds. They stay off the video, take no touches, and don't show in picture-in-picture.

## [1.9.53] – 2026-12-31

### Added
- **Lurk priority per channel:** each channel on the auto-lurk list has a percentage (50% unless you change it), under
  *Settings › Watch streak › Lurk priority* or by holding the channel and picking *Lurk priority*. When more channels are live
  than can be lurked at once, one at 100% gets up to twice the time of one at 50%. Streams your streaks still need come first,
  whatever the percentage; at 0% a channel is lurked only until its stream counts for your streak.

### Changed
- **Settings are sorted by what they are about:** *Chat*, one long list until now, has headings and starts with the text size.
  Video quality and volume are on *Playback*, with ad blocking right after them. The mini player and the notification picture are
  with *Picture-in-picture & background*. Mention alerts are on *Notifications*, and raids and the bars over the chat have a
  page of their own, *Live events*. The stream token options are on *Experimental*. Every setting keeps what you chose.
- *Settings › Watch streak* has a heading for streaks and one for lurking.
- The Mod tab is headed "Moderation" instead of the app's name, and the ⋮ menu no longer lists Moderation while that tab shows.
- The stream manager's *Polls* tab is called *Polls and predictions*.
- **Less battery with the screen off, while lurking and for background lurks:** a picture nobody sees is no longer decoded.
  The stream keeps loading and playing as before, and the picture is back right away when you return to it.
- **Background lurks** and missed-stream saves, always muted, no longer decode or play their sound either.
- **The player wakes the processor less often** whenever no picture is shown.
- **Leaving the app without a window, or turning the screen off, now lurks with sound:** the stream goes on in the lowest quality,
  which saves data and battery, and is back in your quality when you return. Audio only stays audio only. If you had chosen something
  yourself under *Settings › Picture-in-picture & background › Leaving the app without a window*, it stays; *Keep playing* there is as before.
- Busy chats scroll with less work: a new message is laid out in one go, and its menu is only built once you open it.
- More of the app is compiled ahead after an update (event bars, moderation, multi-view), so they have less to do when first opened.

### Fixed
- "Save missed streaks by themselves" showed as off while auto-lurk had it on. It now shows as on and can't be changed until auto-lurk
  is off.
- With the mini player off, "Back on the player" still said "Mini player", though back closed the stream. It says so now.
- The tab bar could come back by itself right after scrolling down.
- The screen stayed on in the multi-view after every stream had ended or was stopped, and with *Audio only* in the mini player.
- The dropped frames figure no longer counts the time the picture was out of sight.
- Switching accounts could delete an account's streaks, watch stats and auto-lurk list when they hadn't come back yet after logging in
  again, for example with the phone's storage full.
- Switching accounts at the wrong moment could end the Android TV login.
- The event bars or the stream info could stay half folded after two quick swipes.
- An `/announce` whose connection broke off could be sent twice without *Send again?* being asked.
- When something in the background fails, such as saving a setting on a full phone, only that fails: the app no longer closes.
- Lists read in several pages (followed channels, moderators, VIPs, blocked terms, Shouts, a past video's chat) no longer close the app when Twitch
  sends the same entry twice.
- Chat messages that Twitch sends without an ID no longer close the app.

### Developer
- Another clean-up of the whole app, mostly of what was added since the last one: repeated code now has one place
  (sharing a text, the user card's actions, starting a playback service, reading Twitch's times),
  and fields and functions nothing used are gone. Nothing works or looks different.
- View models take `ViewModel(screenScope())`, other scopes `safeScope(…)`, and composables that save or send `rememberSafeScope()`.
- `allPages` needs a key and lists each item once.

## [1.9.52] – 2026-12-30

### Added
- **A question before the same message goes out twice:** sending the message you just sent to the same chat again within 30 seconds asks
  *Send the same message again?* first. In chat, multi-view and whispers, also for `/me` and announcements. The same reply to somebody
  else goes out without a question.

### Changed
- **Raids are followed by default.** When a channel you watch raids another, you go along and are counted among the raiders. If you had
  turned *Follow raids automatically* off, it stays off (Settings › Notifications and live events).

### Fixed
- One tap could post a message twice when the connection broke off before Twitch answered: the app's network layer quietly sent it again.
  Chat messages, announcements and whispers are now sent only once. If it is unclear whether one arrived, the app says so before it is sent again.
- **Raids work while you lurk**, also in the background and with the screen off. Auto-lurk goes along to the raided channel, still muted,
  after first finishing a stream that your watch streak needs. Lurks for drops stay where they are.
- **A sent message no longer stays in the chat box** when *Keep keyboard open after sending a message* is off and you tap the
  app's own send button while the keyboard still underlines the last word (channel chat and multi-view chat).

## [1.9.51] – 2026-12-27

### Added
- **The raid banner shows wherever you watch:** in multi-view, on the mini player, over the video in landscape with the chat hidden,
  and as a line with the countdown in picture-in-picture. Go along at once or dismiss it; a dismissed raid isn't followed.
  Picture-in-picture has no room for buttons: tap it to open the app and answer there.
- **Event bars in multi-view:** gift sub levels, goals, leaderboards and the rest of all your channels share one strip over the
  chat, each with its channel's name in its colour. Tap one for everything that is on in that channel. Swipe the strip and the live banners up
  to fold them away, and down to bring them back.
- **Focus in multi-view** (⋮ menu): only the videos and the chat. It is the same switch as the player's.
- **Save clips to the phone:** the new download button in the clip player, and *Save to phone* after making a clip, put the clip in
  *Movies/Ultraviolet* in the best quality, named after the channel and title. It shows in your gallery, can be shared as a video, and stays
  if the app is uninstalled. With the data saver on, clips wait for Wi-Fi like other downloads.
- **The main menu slides out over the stream**, on any screen size: swipe right on the video, or tap the new menu button in the player
  where there is room for it. Pick another channel, browse or change a setting while the stream plays on at its full size. Tap beside it,
  push its edge back or press back to close it; it opens again where you left it. With chat beside the video, start the swipe on the left
  part of the video (further right it hides chat, as before).
- **Several accounts:** *Switch account* in the start screen's menu (and on Settings' account card) adds another Twitch account and
  switches between them without logging out. Each keeps its own logins, watch streaks, watch stats, auto-lurk list,
  whispers, stream info presets and Network list; settings, saved channels and moderation notes are shared. The app restarts for a
  moment to switch. The login screen offers the accounts already on the phone, too.
- The logins of accounts you aren't using are renewed every week, as Twitch ends a login after 30 days without use.
- **Translations in chat:** hold a message and tap *Translate*, and the translation shows under it. It is made on the phone, so the
  message isn't sent anywhere. A language is downloaded once (15 to 40 MB, the app asks first). The app works out which language a message is
  in; if it got that wrong, tap the translation and pick another. Works in multi-view and in the chat of past videos too.
- *Settings › Chat* sets the language to translate to, lists the downloaded ones, and can go back to opening a translation app.
- **The newer features in your language:** event bars, hype train details, extensions, the changelog, watch streak history, focus,
  switching accounts, saving clips, translation in chat, the chat notice switches and the moderation view's questions and logs no longer show in English
  in the app's 14 other languages.

### Changed
- On tablets and unfolded foldables the start screen no longer takes a fixed column beside the stream: the video gets that room.
- On wide screens, settings, watch streaks, whispers, drops, downloads, the moderation lists and the stream manager keep to a readable
  column in the middle instead of stretching from side to side.
- A backup notes which account it was made with. Restoring it with another account in use leaves out that account's streaks,
  watch stats and other records, so they don't replace your own.
- The note about an expired login also shows after the app was closed in between.

### Fixed
- **Status bar after turning the phone:** the clock and icons stay readable when the app's light or dark theme differs from the phone's.
  Before, they could end up dark on dark, for example after leaving fullscreen.
- **Restoring a copy:** tapping one of the copies under *Settings › Backup & restore* did nothing when the page was scrolled down.
- **Changing the language:** the player's notification, the launcher's "Watch …" shortcuts and the *Live now* widget switch at once.
  The widget's and the shortcuts' texts are now translated; they were always in English.
- **Following at a cold start:** no refresh spinner over the still empty page.
- **Close in the media notification:** the channel on screen offers *Try again* afterwards. Before, neither play nor Reload started the stream again.
- **Downloads waiting for a network** go on once it is there, also when Android has ended the app in the meantime.
- **Back after a go-live notification** or a twitch.tv link goes to the page that was open, also when that was a settings page.
- **Channel pages as a guest** say that planned streams need a login, instead of "No upcoming streams published".
- Multi-view on very narrow screens: the ⋮ button no longer falls off the right side of the bar.
- The button that changes the GitHub token (*Settings › Updates*) was named with a noun in the other languages.

## [1.9.5] – 2026-12-26

### Added
- **Fold the event bars away:** swipe up on the gift sub levels, leaderboards, goals, hype trains, polls and the pinned message over
  the chat, and they go like the stream info does. It works in two steps: a swipe up on the video or the stream info folds the
  info and stats, and going on folds the event bars too. Starting on the event bars folds those first. Swiping down brings
  them back the same way.
- *Settings › Live events* sets whether the event bars start shown, folded away or as you left them, and has new switches for hype trains,
  polls and predictions, and the pinned message. *Settings › Playback* sets the same for the stream info and stats.
- **Focus** in the player's gear menu (and *Settings › Playback*): only the video, the chat and what they need. It hides the event
  bars, stats, drop pop-ups, floating chat buttons, some player buttons and all notices in chat but announcements and problems.
- *Settings › Chat* has switches for subs, gifts and raids, redeemed rewards, notes on opening a chat, connection notes
  while you're in one, and chat mode notes. What someone writes with their sub always stays.

### Changed
- Opening a channel no longer writes "Joining chat", "Connected to chat" or that the stream plays without ads into the chat. A
  connection that drops or comes back, and a stream that starts to play differently, still do.
- How you left the stream info is remembered after the app closes.

## [1.9.4] – 2026-12-26

### Fixed
- GIFs in chat no longer cover the messages above them: each gets a line as tall as the picture. The same goes for
  gigantified emotes and the previews of GIF links.

## [1.9.3] – 2026-12-26

### Added
- **Event bars over the chat:** what Twitch runs in a channel, like in its own app: the level and "2 more gift subs to reach
  Level 3" of a gift sub event, the streamer's goals, the top gifters, cheerers and clips, charity drives, and sponsors with
  what they add. A tap opens **What's on** with the rewards per level, the full lists and what is left of the time.
- **New events without an app update:** the names, looks and texts of events, and whole new bars, come from a list the app
  fetches by itself.
- **Twitch extensions in the app:** the puzzle button over the chat (or *What's on* in the ⋮ menu) opens a channel's extensions,
  such as sound alerts, maps and stats. The app asks before an extension uses Bits, follows a channel or learns who you are.
- **Hype trains tell more:** which kind it is (Golden Kappa, Treasure, Mythic, Community, Treasure Chest, shared), gift subs left to
  the next level, cheaper gift subs, the channel's record, and on a tap the conductors and what the level unlocks. A bar also
  says when a train is about to start.
- *Settings › Live events* has a switch for each of these.
- The app tells password managers that its login is the one for twitch.tv, and the login screen says how to find it when a manager
  suggests nothing. Some managers still ask first, as only Twitch could confirm the app to them.
- The login screen and the end of Settings say that Ultraviolet is a hobby project, not an official Twitch app,
  and isn't endorsed by or affiliated with Twitch. For transparency they add that its developer is a Twitch Partner. The login pages say in one
  line that the app isn't official.

### Changed
- Following, the watch streak window and the streak check store what they saw of many channels in one go instead of one channel
  at a time: less work each time Following opens.

### Fixed
- Screen readers read a chat message as one item, and a long press on it opens its menu (reply, copy, user card, moderation).
- Cheers on the light theme are easy to read: the amount is as dark as names are, no longer light purple on white.
- With large text, long choices in Settings and color theme names aren't cut off, and the web login hint under Twitch presence
  isn't squeezed into a narrow column.
- Logging in inside the app on a small phone or in a language with long words: the row under Twitch's page no longer squeezes
  its text into one letter per line, which left the page no room. The longer note above the page hides while you type.
- A missed stream's streak is still saved when you open the channel's next stream before the save ran. The app took the paused streak
  for a lost one and gave up.
- A stream you watched that Twitch didn't count is still found and saved when the channel went live again before the app could ask.
- Extensions work when you open them, reload them or turn the phone after watching for over an hour, and get their live updates back
  by themselves.
- What you buy with Bits in an extension arrives when the twitch.tv login is another account than the app's.
- A short hiccup at Twitch no longer turns leaderboards, goals or the gift sub event off until the app is restarted.
- Two possible crashes: a mistake in the online event list, and a user card where Twitch lists the same moderator action twice.

### Developer
- Removed unused code: two texts in every language, two injected parameters, imports, checks that were always true. The quality
  list of the live and the video player, and the start screen's navigation, are each written once.

## [1.9.2] – 2026-12-26

### Added
- Emote suggestions handle numbers: a single digit finds 4Head, and "moons" finds moon2S, "head4" and "4 head" find 4Head,
  "five head" finds 5Head and "based" finds B4SED.
- After `@`, people are also found by a word inside their name, without its numbers, and with a typo.
- **Changelog:** *Settings › Changelog* lists what changed in every version, also offline. The newest is open; tap another version to
  see its changes.
- Moderation: each channel's page now has its mod bar, *Deleted messages* with who removed them, a *Chat log* you can search,
  unban requests that were approved or denied, and the user card with a tap on any name. The same view opens over a channel's
  chat from the mod bar.
- The mod log is kept for 60 days, and has more in it: shield mode, AutoMod's holds and decisions, blocked terms, AutoMod settings, warnings
  read, unban requests, and possible ban evaders. Chips show only people, messages, AutoMod or the channel.
- User card for moderators: Twitch's own record of someone in the channel (all their messages, what AutoMod held, what moderators did and
  their comments; needs the twitch.tv login), and what the mod log says about them.
- Chat says over a message when its writer is monitored, restricted, a possible ban evader or banned in a channel that shares bans.
- Mod bar: *Clear chat*.
- *Watch streaks* in the home menu: every streak with where it stands now, the ones to watch or save first, and how close each is
  to your longest in that channel.
- Its *History* tells when a streak grew (with the bonus points), was missed, saved or ended, for all channels by day or for
  one channel. It starts with what the app has already noted, as Twitch tells nothing about earlier streams. The streak's
  sheet in a channel and Settings › Watch streak open it too.

### Changed
- Emote suggestions know each channel: the emotes you send and pick in a channel come first there, followed by the ones its
  chat uses most and the channel's own. An emote you use in one channel is known in the others too.
- What you use now counts more than what you used months ago, and after an emote, the ones you usually send with it come
  sooner.
- The emote picker's search learns from what you pick, and the multi-view's chats count for suggestions too.
- Everything risky in moderation asks first and says what it will do: shield mode, chat modes, lockdown, clearing chat,
  deleting, timeouts, unbans, unpinning, blocked terms, VIPs, moderators, suspicious users, and the same as chat commands. Allow and Deny on a held
  message take two taps.
- Moderators see in chat who changed a chat mode, cleared chat or started a raid.
- Moderators can always read deleted messages in chat, also with *Deleted messages* set to hidden.
- Stream manager: *Start streaming* in OBS and *Refund* on a redemption ask first.
- While a past broadcast or clip plays to save a missed watch streak, Twitch is told that you watch it, as its own player does (*Report minutes watched*, needs the twitch.tv login). Before, only live streams were reported.
- Twitch check: tests the request that tells Twitch how far a past broadcast was watched.

### Fixed
- With hundreds of emotes used, a new one never made it into "Most used".
- Taking a channel off the auto-lurk or watch streak list ends the lurk playing there, and the next channel gets its place.
- After *Try again*, an older retry no longer cuts into the wait before the next one.
- *Translate* offers the share sheet when no app on the phone translates selected text, instead of an empty list.
- Messages that moderators removed while chat was reconnecting stay removed in the chat history kept on the phone.
- Chat no longer stays seconds behind after a late stream ended or the data saver stopped it.
- Stop on the lurk notification: a stream whose watch streak is still to keep rests for an hour and is then lurked again, also when you
  started the lurk from a live notification. It no longer starts again sooner when Android ended the app in between.
- *Lurk* on a live notification: when it can't start, the auto-lurk that made room for it goes on right away.
- *Listen* on a live notification has sound when the stream before was muted.
- A prediction, paid vote or community goal gift whose answer got lost isn't charged twice when you close the dialog and send the same
  again, and your points in it are no longer shown doubled.
- Live notifications and category and title alerts are no longer lost when Android stops the check while their pictures load.
- A missed stream is no longer forgotten when the channel goes live again before its watch streak was saved: it can be saved for its full 24 hours, and goes ahead of the lurks.

### Developer
- moderation.db is at version 2: the new table `mod_log` and two indices (an automatic migration; notes stay).
- Twitch check has a row for the user logs.
- `:app:lintDebug` passes again (`MultiViewService`'s notification).

## [1.9.0-beta.2] – 2026-12-25

### Fixed
- **Back gesture:** swiping back from Catch up, Settings, a category and other pages moves the page off to the right with your finger, as the back arrow does. It used to shrink and vanish.

## [1.9.0-beta.1] – 2026-12-25

### Added
- **Ultraviolet in fourteen more languages:** Brazilian Portuguese, Chinese (simplified and traditional), French, German,
  Italian, Japanese, Korean, Polish, Russian, Spanish, Swedish, Turkish and Ukrainian. It follows the phone's language.
- **Language** in Settings › Appearance: Ultraviolet in another language than the phone. On Android 13 and later Android's
  own per-app language setting shows the same choice.
- A video on mobile data follows the **data saver** like a live stream: stopped with "Play anyway", capped, or sound only. Fully saved
  videos always play.
- When Android doesn't let the app watch a missed stream by itself, the notification says so right away and names the setting.
- **Chat in step with the video.** When the stream runs further behind than usual, such as about 20 seconds in some ad
  breaks, chat waits by the same amount, so it doesn't give away what comes next. A note over the chat says so, with
  *Show now*. Never where you moderate; Settings › Chat turns it off.
- **Slow mode countdown** on the send button: it shows the seconds until you can write again.
- **Bring back what you sent:** with an empty chat box, the button at its end lists your last 20 messages to use again
  (up and down do the same on a keyboard). They are kept in memory only.
- **One queue for all channels you moderate:** Menu › Moderation › *All queues* has their held messages, unban requests
  and suspicious users in one list.
- **Mark users as suspicious:** monitor or restrict them from their user card, the suspicious users list or with
  `/monitor` and `/restrict`. Needs logging in again once.
- **Catch up:** a button on the Following page plays the best clips of your channels from since you last watched each of
  them, one after another. Clips you have seen don't come back, and "I'm caught up" puts the rest away.
- **Sort and filter Following:** live channels by viewers, start time, how much you watch them, name or category; only the
  categories or languages you pick; and a search in names, titles, categories and tags. Offline channels sort too.
- **Groups of channels:** make your own (friends, speedruns, music), show one with a tap on the Following page, or have the page
  under your groups' headers. A channel's menu has "Groups…".
- **Buttons on live notifications:** *Lurk* and *Listen* start right there without opening the app, *Multi-view* adds the channel
  to your multi-view for later. The notifications show the streamer's picture too.
- **Switch streams inside the player.** A new button in the player lists who's live: the channel you watched before this one,
  the channels you follow, and more streams in the same category. In fullscreen it slides in from the side and fullscreen
  stays on. When a stream ends in fullscreen the list opens by itself. It can also be put on a gesture ("Switch stream").
- **Volume and quality for each channel.** What you set in the player stays with that channel, the quality separately for Wi-Fi
  and mobile data. Settings › Playback can switch this off, set the volume for all other channels, and forget what was saved.
- **Volume up to 300%** for quiet streamers. Above 100% the slider turns orange, and loud moments are held back so they don't
  distort. It works in live streams, past videos and multi-view.
- **Saved multi-view groups.** Save the streams on screen with their layout, sound and delays under a name, and open them again
  from the multi-view's new ⋮ menu or from an empty multi-view, which also shows how many of a group are live.
- **Line up streams** in the multi-view, for streams that show the same event: all of them play equally far behind live, and
  − and + on each stream move it in steps of half a second until they match.
- **Volume and "Switch stream" for each stream** in the multi-view's stream menu.
- **Predictions and polls:** tap an outcome or a choice in the banner over the chat to put channel points on it or to vote, in
  a single stream and in multi-view. The app always asks first, and the banner shows your own points, votes and winnings.
- **Community goals:** a Goals tab in the rewards sheet, when the channel runs some, shows how far they are and lets you give points.
- **Share your resub:** when Twitch has one of yours to announce, a banner over the chat offers it, with a message and your streak.
- **Raids count you in:** going along with a raid now tells Twitch, so you count among the raiders.

These need your twitch.tv login.
- **Settings › Twitch check**: one tap tests follows, streams, chat, emotes, points, streaks, drops, Shouts, moderation and
  more with your login, and shows what works and what Twitch refuses. Nothing on your account changes: follows, claims and
  redeems are only rehearsed. The results can be shared without account or channel names.

### Changed
- Numbers, dates and shortened counts ("1.2K") are written the way the app's language writes them.
- Rows of buttons that don't fit side by side go on below instead of being squeezed, and long page titles get smaller before
  they are cut off.
- **Auto-lurk** also runs in quiet hours set to "No notifications"; "No checks" still holds it back. It runs without the notification
  permission too.
- Stop on the lurk notification: a watch streak channel whose streak is still to keep may be lurked again after an hour.
- **Video downloads** wait for Wi-Fi when the data saver has anything set for mobile data, or the day's limit is used up.
- **Logging out** also removes watch stats, stream info presets, the Network list, schedule reminders and used rewards. A copy of
  the lists and stats stays under Backup & restore.
- "Log in again" refuses another account: log out first. "Continue without login" after an expired login forgets the twitch.tv and TV
  logins too.
- Follows, claims and cheers use the TV login only when it, the app's login and the twitch.tv login are one account.
- User script rules without a domain run on twitch.tv only, no longer on payment pages.
- The row with your points and the two list buttons always shows above chat when you are logged in.
- Chat search goes through all 10,000 messages kept for a channel.
- A stream without a network for 10 minutes stops while the app is out of sight, to save battery. The OBS remote disconnects after 5
  minutes out of sight and comes back by itself.
- **Auto-lurk**: a stream that failed to play while its streak is still to keep is tried again after 5 minutes, then 10, then every 30,
  instead of always after 30.

### Fixed
- "1 replies", "1 messages" and other counts of one are written correctly.
- Streams between two checks are found also for channels that keep no past broadcasts, and streams still to keep are lurked before the
  check goes through the offline channels.
- Downloads that lost their network go on by themselves, also with the app closed.
- Points spent on another device or on twitch.tv change the balance right away.
- A drop that couldn't be claimed says so. Turning off farming ends the running farm lurk at once.
- A timeout from the chat history no longer strikes messages sent after it ended.
- A chat opened in the moment Twitch moves the connection no longer stays silent.
- Schedule reminders ask for the notification permission, move with the stream, and stay quiet when it was cancelled.
- Restoring a backup no longer announces every channel that is live as having just started.
- Top streams show in Browse also when the top categories don't load. Previews no longer push emotes out of the image cache.
- OBS remote: addresses like `[fe80::1]:4455` work, and a first read that fails is tried again.
- Rewards: buttons wait while a change is being saved, and all open redemptions are read, not only the first 50.
- With "Cut the connection", nothing goes out on mobile data in the first moments after a start either.
- After a logout, the old account's screens stop loading and the Live now widget is refreshed.
- **"30 days" of a channel's clips** only had the first week of them.
- An offline stream's message in the multi-view no longer lies over its name on a small tile.
- **Menus in Settings open at their arrow** on the right, not at the left edge of the screen.

### Developer
- Texts that were written in the code (login, clips, network errors, notes when a stream starts, chat events, 7TV and Shared
  Chat lines, the Twitch check) are string resources now; `core/twitch` lists its sentences in `text/CoreText.kt`. See *Texts
  and languages* in `docs/DEVELOPMENT.md`.
- The debug log tells refusals and failures by kind only (`DebugLog.reason`).
- Reconnect waits start over only after a connection held for 30 seconds (`Reconnector`).
- `ViewerGql.lastStreams` reads the last stream of up to 100 channels in one request.

## [1.8.45] – 2026-12-24

### Added
- **Delete your own chat messages** in your channel and where you moderate: swipe one to the left or hold it, then tap Delete.
  Twitch doesn't offer this to viewers.
- **Automatic backups** (Settings › Backup & restore): choose a folder and a backup is saved there once a day when something
  changed. The files stay when the app is uninstalled; after a reinstall, choose the folder again and tap one to restore it.
  A notification tells you when backups have been failing for days.
- **Sound for muted parts of past videos** (Settings › Playback › Past videos): where Twitch muted a video for its music, the
  app plays the original sound as long as Twitch's servers still have it, usually for half a day to a day after the
  stream, on some channels for weeks. A video you save in that time keeps its sound for good.
- "Twitch muted this part" shows when there is no sound left to play.
- **Copies on this phone** (Settings › Backup & restore): the app keeps a copy of your settings, lists, moderation notes and
  watch stats once a day, and before a logout or a restore. Tap one to go back to it.
- Backups now have your moderation notes, watch stats, night mode and where you left off in videos.
- **Ad breaks go on from the stream's recording** when Twitch has no ad-free copy of it: about 20 seconds behind live, then
  back to live after the ads. Until now the picture stood still for the whole break.
- **Past broadcasts without built-in ads:** Twitch has started to put ads into some replays. With Block ads on, they play
  without them.

### Changed
- **Ad-free copies** are asked for in the order that has the fewest ads on Twitch now, so a break is skipped sooner when you
  aren't logged in to twitch.tv.
- A restore checks the file first, leaves out damaged parts, and undoes itself if the app keeps closing with it.
- A saved backup is read back to make sure it is whole.
- Deleting a download, a moderation note or the kept chat messages, and resetting the data use counts, asks first.
- Highlights and filters: regular expressions and words with many `*` that could make chat stand still aren't used. Settings lists them.
- **Smoother ad breaks:** the ad-free copy takes over and hands back at the exact moment, so nothing repeats or is missing and
  you stay as close to live as before. More copies are tried, and the likeliest are ready before a break starts.
- **Fewer ads to begin with:** streams are asked for in a way Twitch starts with ads less often, and reloading one no longer
  brings new ads.
- **Ad notes stay out of the way:** one small line at the bottom of the picture, and only when it really stands still. This goes
  for the mini player and multi-view, too.
- Blocked ads are no longer downloaded in the background. Your watch time is reported as before, through ad breaks too.

### Fixed
- A damaged settings file no longer keeps the app from starting. It comes back from the last copy.
- Offline videos are no longer deleted when their list gets damaged or lost.
- A short fault of Android's key storage no longer logs you out of everything for good.
- Watch stats and chat history survive a phone clock that is wrong for a while.
- Lists the app can't read in full keep what can be read, and the rest is kept aside.
- Whispers of the last account are deleted at a login with another one also when its login had expired.

### Security
- Updates without a checksum from GitHub aren't installed.
- A restored file can't turn on sending streams through someone else's server.
- Answers without an end from emote, chat log and other services can no longer use up the phone's memory.

### Developer
- The tests for damaged settings files and stored lists pass on Windows too, so publishing from a PC works again. The app
  itself wasn't affected.
- The `.cmd` files in `scripts/` report a failure to the program that started them; they said 0 after waiting for a key.
- `make-key` makes the key's password with the system's cryptographic random numbers, and keeps an old password file whose
  key is missing.

## [1.8.44] – 2026-12-23

### Added
- Chat now shows every event the app gets from Twitch, except private whispers. New in any channel: ad breaks, the
  stream starting and ending, title and category changes, pinned messages, raids to other channels as they are announced
  or called off, hype train levels and who leads it, channel goals, new, changed and removed rewards, 7TV emotes added
  and removed, who was timed out or banned and for how long, channels joining and leaving a Shared Chat, and the channel
  points you earn.
- In channels you own or moderate, chat also shows new follows, shoutouts received and what happens in moderation: who
  timed out or banned whom, messages AutoMod holds and what became of them, unban requests, suspicious users, read
  warnings, Shield Mode and AutoMod setting changes.
- On your own channel, chat also shows new subs the moment they happen (one card, also when the viewer shares it later),
  subs that ended, redemptions you complete or refund, and charity campaigns starting and ending.
- These are small rows instead of cards, and follows or timeouts in a row share one. Settings › Chat has a switch for
  each group, all on: "Follows, ads and stream changes in chat", "Moderation in chat" and "Channel points you earn in
  chat". Pins follow "Polls and hype trains in chat".
- GIFs sent in chat show as moving pictures instead of their title. Settings › Chat › "Show GIFs in chat" turns them off
  (they load from GIPHY, as on Twitch).
- Multi-view chat shows subs, raids and announcements from before you opened it among the earlier messages, as a single
  stream's chat does. "Load earlier messages" shows them too when it reads the chat log service.
- **Undo any of your recent timeouts and bans**, not only the last one: the Undo button in the mod bar lists them, typed commands
  and ban waves included, until they run out or the app closes.
- **Allow** and **Deny** on messages AutoMod holds, right in chat.
- Emote suggestions know what emotes mean: `:laugh` finds KEKW and OMEGALUL, `:sad` finds Sadge and BibleThump. The emote
  picker's search does too.
- Emote suggestions forgive typos (`:kapap` for Kappa) and find names the keyboard split into words ("feels good" for
  FeelsGoodMan).
- A lone `:` lists the emotes you and this chat use most, and `:kekw:` turns into the emote when you close it.
- Right after an emote, the suggestions offer it again, what you usually send after it, and the 7TV and BTTV emotes that
  go on top of it.
- Power-ups used without a message now show in chat: on-screen celebrations, emote unlocks and a channel's own power-ups,
  with their price in Bits or points. On your own channel they are in the stream manager's activity list too.
- Polls, predictions, hype trains and raids to other channels show as cards in chat when they start and end, as well as in
  the banners over it. Settings › Chat › "Polls and hype trains in chat" turns them off.
- Points given to a community goal show in chat, added up per viewer.
- Signed in, chat says when its modes change (slow, followers only, emotes only, ...) and what became of your own message
  that AutoMod held. Guests already saw the mode changes.
- Subs, raids and announcements from before you opened a channel show as cards among the earlier messages.
- Moderator anniversaries and gifted drops have their own cards.
- **Shouts** (Twitch's beta): read the Shouts streamers send you, react to them and claim their channel points from the
  home menu, with a notification when a new one arrives. If Twitch lets you send Shouts, write one to a viewer group,
  with a clip, from there or from the stream manager. Nothing of this shows unless Twitch says your account has Shouts;
  it needs the twitch.tv login in Settings. Settings › Chat › "Shouts" turns all of it off.
- **Swipe a chat message to the right to reply to it**, in a stream's chat and in the multi-view's.
- **Pinch the chat** with two fingers to make its text bigger or smaller, also in a past video's chat replay. It is the same size
  as Settings › Chat › Chat text size.
- **Push or flick the mini player off the left or right edge** to close it.
- **Swipe banners over the chat away** to either side: polls, predictions, hype trains, pinned messages, raids and Shared Chat.
- **In landscape, swipe left on the video to show chat and right to hide it**, on live streams and past videos. Settings › Player ›
  Swipes on the video turns it off along with the other swipes.
- **Tap the tab you are on** (page or category) to go back to the top of its list.
- **Hold a past video** to play it at 2× until you let go.
- Tips for these at the end of the start screen's lists.

### Changed
- Logging in asks Twitch for three more permissions: shoutouts received, charity campaigns and AutoMod settings. Log in
  again to see those in chat; everything else works with the login you have.
- **Swiping a chat message to the right now replies where you moderate too.** It deleted the message before.
- **Where you moderate, swipe a message to the left for what you can do about it**: delete, warn, ban, or a timeout of 1 minute,
  10 minutes, 1 hour, 1 day or any other length. Nothing happens until you tap one. (It gave a 10-minute timeout at once before.)
- The same buttons are now on top of the menu you get by holding a message, and new messages wait while that menu is open, so
  it doesn't move under your finger.
- Emote suggestions learn from you: your favorites, the emotes you send and the ones you picked before for the same letters
  come first, and so do the ones chat is using right now. What is learned stays on the phone.
- Emotes you have used are found by their initials without a `:` ("fgm" for FeelsGoodMan).
- The bars on the home screen slide in and out without being built again each time you change scroll direction.
- Opening and closing the keyboard under a stream: the stream info and banners fold away along with the keyboard instead of
  vanishing in one jump. Emote and name suggestions, and the "Replying to" line, grow and fold too.
- Over the video, the spinner, "offline" and error messages, the ad break notes and the play button fade in and out. The
  spinner keeps turning from looking for the stream to its first picture instead of starting over.
- The floating Rewards and Bits & subs buttons fade when you start and stop typing.
- Multi-view: opening the chat, switching the layout and making another stream the large one glide into place, and the
  videos are no longer taken down and set up again for it.
- Starting the app no longer flashes a spinner for a moment.

### Fixed
- Back from the mini player, chat always goes on where it was. Tapping the mini player right after minimizing, or opening
  the playing channel from a list while its screen was still open underneath, sometimes started chat over, with a new
  "Joining chat…" and "Connected to chat".
- "Connected to chat" no longer goes missing when the same chat was already being read, or was just left.
- Back after chat was disconnected in the background, it says "Reconnected to chat" as after any other drop, and fills in
  recent messages missed meanwhile (if Settings › Chat history allows the recent messages service).
- Chat opens at its newest line when you come back to it, instead of showing its oldest lines for a moment.
- The Lurk button of a watch streak reminder starts a lurk again, instead of playing the stream with sound.
- Paying for a sub: a payment page with unusual characters in its address could be cut off, with the bank's check opening
  in the browser, where the payment couldn't be finished.
- Get Bits: payment links that anyone can make (Stripe's payment links, PayPal.Me and donation pages) open in the browser
  when someone posts one in the chat there, not inside the app's purchase page.
- Following › Activity: a break that began days ago says "Now" instead of standing under "Today" with an old time.
- Following › Activity: when no schedule could be read, the page says so and offers another try, instead of looking as if
  it were still loading.
- The best emote and @name suggestions could end up out of sight to the left when you typed on.
- Chat with an account could stand still for a moment at a timeout or ban, while the app asked Twitch whether you moderate
  the channel. With a bad connection it asked again at every one.
- Opening a channel asked Twitch up to three times for the list of channels you moderate; once is enough.
- Busy chats take less work: lines read only for their first-time chatter mark are no longer taken apart when they have none.
- A gigantified emote is drawn big in chat, as on Twitch.
- Message effects and Gigantify have their names and prices again where Twitch uses its other names for them.
- Charity donations show the right amount (15.50 instead of 1550).
- Subs, raids and announcements no longer go missing for the whole visit when Twitch's server failed just as chat
  connected, and chat says so if Twitch refuses them.
- Subs and raids missed during a disconnection appear where they belong in chat instead of at its end.

## [1.8.43] – 2026-12-23

### Added
- Gray placeholders in the shape of what's coming while Following, Browse and a category load.
- Following › Activity is grouped by day: Today, Tomorrow, then the date.
- Whispers show pictures, times and an unread count.
- The Moderation list shows channel pictures and the LIVE label.

### Changed
- Smoother lists and screens while they load: Twitch's answers are now read and unpacked in the background instead of on
  the thread that draws the app.
- Emotes on screen load sooner in a channel with many emotes, instead of queueing behind the emotes loaded ahead.
- Chat lines with emotes take less work to show while scrolling, and emote suggestions appear faster while typing.
- Chat, moderation and stream manager connect faster: what they listen to is asked for side by side.
- Less background work while nothing plays.
- Settings: a small title bar, both logins on one card, the pages grouped on cards. Message times, deleted messages,
  Shared Chat, /me messages and the font are menus instead of long lists; light or dark is chosen with chips.
- The login screen has the app's logo, one clear main button, "Continue without login" below it and the browser last.
- The start screen's pills show the picked section's name on phones too. "Top categories" and the like have shorter
  names: Categories, For you, Network. Category tiles are larger and fill the width.
- On an upright tablet a channel's video takes the whole width, with chat below it.
- A viewer's card has Mention, Reply, Whisper and Channel as round buttons, the rest as chips.
- The Rewards sheet's two switches are chips, so the rewards start higher up.
- Failed loads show as a quiet note with Try again instead of a red block; empty lists have a rounder look.
- The drops reminder's main button is "Link account".
- A channel's page has a lower banner on wide screens.
- Settings: every page is made of the same rows. A tap anywhere on a switch's row switches it, short choices wrap onto a
  second line instead of running off the screen, and long pages (Playback, Player, Chat, Appearance) have titled groups.
- Settings: how far behind live to play is under Playback, where the page list and the search already said it was.
- Following and Browse: channel rows look the same in every list, with the press highlight around the picture. Empty lists
  say why in the middle of the page, and a list that couldn't be loaded has a Try again button.
- The channel screen shows the channel's name in front of the stream's tags; a tap opens its page.
- Channel pages: a live channel has the LIVE label, viewers and category on one line and its title under it, instead of a
  block of red text, and guests no longer see an empty grey bar.
- Drops, downloads, whispers and watch stats share one window layout.
- Deleting a whisper conversation asks first.
- Start screen: the app's name and buttons at the top read clearly over a list that scrolled under them, and the "Watch
  together" button shrinks to its icon while scrolling down and no longer covers the last card.
- Past videos and clips on a channel's page ask guests to log in instead of saying that loading failed, and the page's ⋮ menu
  is in its title bar.
- Message, player and stream menus have an icon for every action. Guests no longer see Mention and Reply, which need a login.
- Settings: the twitch.tv login card is short, with its details under Advanced, and the TV login card shows once there is a
  twitch.tv login to add it to. Long explanations on the Watch streak page are shorter.
- Polls, predictions and drops use the same bars, with the names of a prediction's sides in the normal text color.
- A message's menu starts with Reply and Mention, then copying, then the author; the player menu's rows line up.
- Chat: small labels over messages (first message, redeemed rewards, replies) take less height, text lines up with the
  stream info above, and highlighted messages have a quieter background.
- App text uses American spelling throughout (color, gray, canceled).
- Get Bits, Subscribe and Gift subs: a payment provider's page, such as PayPal's, now has a line above it that names the
  site. Links in Twitch's chat on such a page open in the browser, and user scripts don't run there.
- Other apps can no longer change what plays, or show the video themselves; play, pause, seeking and mute from the
  notification, the lock screen, headphones and watches work as before.
- The app's own connections are always encrypted. The exceptions are the ones that can't be: OBS on your network, and a
  chat log service you entered with http://.
- The words on buttons for the same action are the same everywhere (Cancel, Save, Refresh, Try again, Delete).
- Multi-view: earlier chat follows your chat filters and highlights, and a tile the data saver stopped says so, with
  "Play anyway".
- Start auto-lurk (menu and Quick Settings tile) also works when only Farm drops is on.
- `/regular expressions/` in the chat filters that could freeze the app (such as `/(a+)+$/`) are ignored.

### Fixed
- Watch streaks: a background lurk that breaks off before the stream counted no longer uses up that stream's reminder;
  the stream is lurked again, or you are reminded.
- Watch streaks: a stream counts as watched after 10 minutes of it playing. Paused time no longer counts, and streams
  watched in the multi-view or the mini player now do.
- Auto-lurk leaves room for the multi-view: its streams take Twitch's two credited places like the player's, and a channel
  open in a tile isn't lurked as well.
- Auto-lurk no longer cuts a lurk short for a streak without a place for it, and a stream closed by swiping the app away
  no longer holds a place.
- Turning auto-lurk off in Settings ends the lurks that are playing.
- Watch streak bonuses, points and drop progress are no longer missed for a whole stream after a short network outage at
  its start.
- Multi-view: moderator commands such as `/ban` are carried out instead of being sent to chat as a message.
- Messages removed by a timeout, a ban or a chat clear stay marked as deleted in the chat history kept on the phone.
- A reward Twitch once called out of stock can be redeemed again in the same stream when it is back.
- Drops: a failed automatic claim is tried again, and drops earned while auto-claim was off are claimed once it is on.
  A short network outage no longer stops a drops lurk that works.
- A deleted whisper conversation stays deleted; only whispers written afterwards bring it back.
- 7TV, BTTV and FFZ emotes that couldn't be loaded are tried again after 2 minutes instead of 30.
- Leaving a chat while it was still connecting could keep its connection to Twitch open for as long as the app ran.
- The watch streak's text above chat was cut off on narrow screens or with large text; it shows the flame and number.
- A channel's page said "No bio yet" while it was still loading.
- Two highlighted chat messages in a row no longer run into each other.
- Pale 7TV name gradients can be read on the light theme.
- Moderation no longer says that you moderate no other channel when the list couldn't be loaded.
- Stream cards: the last line was cut off by the card's round corner, and a long category name by its edge.
- The waiting circle under the twitch.tv login page was squashed, and small icons in the pinned message, the reconnecting
  bar, the mini player and signed-in pages were drawn too small.
- A phone held sideways plays the stream full screen with chat again; the layout with the start screen beside the channel is
  for tablets and unfolded foldables, and had squeezed the video into a small strip.
- The buttons over the player, on multi-view tiles and at the top of Following and Browse sit at the edge, and the volume's
  number stays on one line in a narrow player.
- Browse: the search button goes to the search box when the list was scrolled down, and fast typing no longer loses letters.
- Light theme: the clock and battery were dark on the player's black strip. Past videos have that strip too.
- Rows of tags, categories and unfinished videos on the start screen scroll to the screen's edge instead of being cut at the
  margin.
- Multi-view: live banners leave most of the chat's room to the chat in landscape too.
- Past videos: the last chat line ran under the navigation bar.
- Settings search shows each result by the setting's name with its explanation under it, and a choice with the setting it
  belongs to. It finds the third-party proxy, puts matches at the start of a word first, and opens the right page for the
  stream token settings. The date format shows today's date as its example.
- Long poll and prediction titles, category names and conversation names end in "…" instead of being cut off.
- The player's menu closed by itself after a few seconds, along with the buttons over the video; also in past videos.
- Multi-view: the streams jumped up when the bar above them went; they now move with it.
- Tablets and unfolded foldables on Android 16 and later, where an app can't turn the screen: the full screen button, which
  did nothing there, is gone, and its gesture hides the chat instead.
- Menus of buttons at the screen's edge touched the edge.
- Screen readers say what the "Watch together" button is, and watch stats say "1 day" instead of "1 days".
- Dark names in pinned messages and Twitch's purple in small text are lighter in the dark theme (darker in the light one).
  In the light theme, pale names in chat and the latency's amber and green are darker, so they can be read.
- Unfinished videos show the time left also when the channel's name is long.
- The colored edge of sub, raid and announcement cards runs along the whole card, and percentages of polls and predictions
  are rounded instead of cut (64% and 35% now read 65% and 35%).
- Times under a minute say "now" instead of "0 min. ago".
- Browse no longer says that nobody is live with a tag when the search for it failed.
- Following raids: a stream you lurk in or play as audio only stays that way in the raided channel, instead of starting
  at full volume. A raid no longer takes you off a twitch.tv purchase or login page; it is followed once you close it, if
  that is within a minute.
- Multi-view: when the only stream you hear raids a channel already in the view, that channel is heard now instead of
  everything going silent. Raids out of your own channel are not followed there either.
- The stream manager shows a raid out of your channel, with Cancel, also when it was started with `/raid`, on twitch.tv or
  before you left the page.
- The raid countdown is right on phones whose clock is off.
- Raid and bot-flood warning: a raid on a Shared Chat partner is no longer called a possible bot raid. Lifting a lockdown
  started right after opening the channel no longer turns off chat modes that were on before.
- Networking no longer counts a raid on a Shared Chat partner as one on you.
- Opening a channel or the multi-view during a short network outage no longer leaves it without raids, polls, points, drop
  progress, moderator tools or stream info until it is opened again.
- Security: another app on the phone could open any screen of Ultraviolet with its own data in it, Twitch's page for
  approving a login included. From outside, only links to channels, clips and videos open now.
- Security: other media apps could read the address of the stream you watch, which holds your viewing token.
- Security: a reply to a message from a chat log service could have sent chat commands of that service's choosing in
  your name when written as `/me`.
- Logs you share leave out IPv6 addresses too, not only IPv4.
- A manipulated settings backup can no longer fill the phone's memory or storage while it is restored.
- **Watch streaks and drops:** a stream the background lurk couldn't play gets its reminder; saving a streak goes on after
  a dropout; Stop on its notification is final; a watched minute Twitch didn't take is sent again; farming no longer
  picks a channel that is being lurked already.
- **Playback:** a paused or stopped stream no longer starts by itself after a network or settings change; the volume
  after unmuting is the one from before, also with the gesture; a call that ends no longer starts a stream you paused;
  chat comes up by itself when Twitch couldn't be reached at first.
- **Multi-view:** tiles come back when the network does; a playing tile is no longer covered by "couldn't load"; chat you
  missed while it was hidden goes where it belongs.
- **Chat:** text typed while a message is being sent stays; Send no longer stays off after leaving mid-send; polls,
  predictions and pins whose end was missed go away; no such banners with live events switched off; a 7TV change stays when
  the channel is opened again, and a failed switch of a 7TV set keeps the old emotes; the Follow button comes back when
  Twitch didn't answer at first; "Streak kept" no longer stays on the chip.
- **Moderation and stream manager:** `/timeout` with a huge number no longer closes the app; a user card shows a ban or
  timeout made from it; blocked terms and bans are read each time they open; old problems go once solved; stream info, polls
  and rewards say when they couldn't be loaded, with "Try again".
- **Start screen and Settings:** a failed search says so and can be tried again; schedules that couldn't be read are
  asked for again soon; pull to refresh works in a category; category alerts switched on elsewhere are no longer undone by
  the Settings page; go-live checks keep the chosen interval; a restored backup's checks start at once.
- Logging out also removes the whispers kept on the phone, and an answer meant for the last account isn't shown to the
  next.
- Settings search finds the settings it had missed: follow raids, clip previews in chat, pronouns, what to do at the daily
  data cap, and the notification rules.
- Followed categories no longer appear unseen above the top of the Following page while it loads.
- Opening a link from a past video's player says so when the phone has no browser.
- Reopening the app from Recents no longer opens the Drops window again.

### Developer
- Shared interface parts in `ui/common` (`ChannelRow`, `Avatar`, `SectionTitle`, `LabelBadge`, `LiveBadge`, `ErrorNote`,
  `FullScreenDialog`, `SwitchLine`, `CheckLine`, `ProgressBar`, `VoteRow`, `TextTab`, `MenuEntry`, `EdgeRow`, `ChipRow`) and
  `ui/settings/SettingsRows.kt` replace each screen's own copies.
- Workflows pin their actions to a commit, run the tests before the release key is in reach, and leave the repository's
  write token out of the checkout. The Gradle download is checked against its published checksum.
- More shared interface parts in `ui/common` (`ConfirmDialog`, `BackTopBar`, `ChipChoices`, `rememberCopy`, `openOrTell`,
  `FullscreenButton`), and a test that every settings row can be found by the search.
- `catching { }.orElse { }` in `core/twitch` instead of try blocks that had to let cancellations through.

## [1.8.42] – 2026-12-22

### Changed
- Smoother screen changes: slides start more gently and are easier to follow, and clipping the moving player and chat
  costs less on every frame.
- Closing the mini player slides it off over the nearer edge of the screen instead of blinking out.
- The start screen's bars slide all the way off the screen when they hide.
- Poll, prediction and hype train bars move to their new values instead of jumping.
- The "Watch together" and "Chat paused" buttons grow in and shrink away instead of popping.

### Fixed
- The video no longer goes black for a moment when a channel shrinks into the mini player or opens from it: the last
  picture stays until the new window has its own.
- Closing a channel into the mini player often skipped most of the way or vanished before it got there. It now glides
  the whole way, even when the screen under it takes a moment to load.
- After reopening a channel quickly from the mini player, or minimising one opened from another channel, the next
  closing had no movement at all.
- Minimising with the button or back could jump sideways first if the video had been pulled down and let go before.
- Closing the small lurk or audio-only mini player no longer flashes the big one on its way out.
- Chat banners, the pinned message and the notes over the video fade out whole instead of going blank at once.

## [1.8.41] – 2026-12-22

### Added
- Hold a channel on the Following page (live or offline) to put it on the auto-lurk list or take it off. The menu behind ⋮ has it too.
- Settings › Watch streak says when notifications aren't allowed, which auto-lurk needs.
- **Names on the tab bar** (Settings › Appearance and start screen): each tab's name next to its icon. On for new
  installs, off for apps already in use.
- **Empty lists say what to do:** Following without channels, or with nobody live, explains itself and has a button to
  Browse (guests also get Log in). A search that finds nothing says so.
- **Log in where it's needed:** guests get a Log in button in place of the chat box, in Browse and in search.
- A tip about the latency and stats boxes.

### Changed
- Auto-lurk is on from the start. It only plays channels you picked for watch streaks or auto-lurk, and it stays off if you had turned it off. The first channel you pick asks for the Android permissions it needs.
- **Settings** is grouped under headings (Watching, Chat and notifications, Streaks and streamers, The app,
  Advanced), with plainer descriptions; Scripts, Experimental and Debug are last.
- **Start screen menu** in groups: everyday things first, then the moderation and streaming tools, logging out last.
- **Logging out asks first** and says what is removed from the device.
- New installs start without the latency and stats boxes under the video (the gear on the player shows them). Apps
  already in use keep them.
- **One login sets up everything.** Right after logging in, one more tap on Twitch's Authorize also connects the TV
  login, so redeems, bonus and drop claims, follows and cheers don't ask for anything later. After a login through the
  browser, the same step takes the twitch.tv sign-in that streaks, drops and ad-free viewing need. It can be skipped.

### Fixed
- A short loss of connection no longer ends a background lurk and skips that stream for half an hour: the lurk waits and picks up again.
- The channel you're watching in the app is no longer started as a background lurk over and over, nor do you get a reminder for it.
- A request Twitch refuses for another reason than an expired login no longer uses up the login's refresh token, which
  works only once: one less way to be logged out.

## [1.8.40] – 2026-12-21

### Added
- Search shows the app creator's channel first, with an "App developer" badge, until you type something that isn't
  its name. Settings › Creator support › "Show the creator in search" turns it off.
- Search results show a tick on Twitch Partners.

### Changed
- Channel search puts larger and verified channels first instead of small channels with a similar name. The exact
  name you typed still comes first, and live channels still get a boost.
- Drop progress no longer has a bar of its own above the chat. It pops up at the bottom edge of the player, under the
  controls, for 3 seconds when a drop moves on by at least 5 minutes and when it finishes (it is claimed by itself
  while "Claim automatically" is on). Swipe it left or right to send it away. The Drops window's settings have "Pop-up
  time" and "Keep the progress bar on screen" (off).

## [1.8.39] – 2026-12-21

### Fixed
- The background chat, multi-view and streak-save notifications each have their own slot: they shared one number,
  so one could replace another's while both ran.
- Multi-view: stopping it in the moment its background playback was starting could close the app (Android ends an
  app whose service is stopped before it showed its notification).
- Updates: closing Settings during a check no longer leaves "Checking…" with no button, and closing it during a
  download no longer throws the finished download away; a failed download removes its half file, and install
  sessions left by earlier tries are cleared.
- Updates: the confirmation to install is only opened while the app is on screen; otherwise it comes as a
  notification (Android dropped it without a word when the app was in the background).
- "Live now" widget: shows followed channels also when Android started the app just to update it (the login was
  still being read), and the go-live check fills it with what it just read instead of asking Twitch again.
- Data usage: the day's file is written only when something was counted, not every minute while the app idles.
- Go-live notifications: after a long stretch of failed checks (Twitch unreachable, the data saver cutting mobile
  data) the next check comes within one interval again; it could be up to five hours away.
- Watch streaks and auto-lurk: the same for the streak check. After a long stretch of failed checks the next one
  comes within 15 minutes again instead of up to five hours later, so a stream in between is seen live.
- Stream alerts: turning go-live notifications back on no longer announces every channel that already matches a
  category or title alert; like the go-live check itself, the first check only takes note.
- Go-live notifications: logging in to another account, or logging in after using the app without one, no longer
  announces every followed channel that is already live as having just gone live.
- "Remind me" on a scheduled stream: the bell and the reminder can no longer disagree when the list reloads in
  the moment it is tapped.
- Debug report: a crash while the app starts (before its first screen) is kept as the last crash too.
- Chat no longer drops to read-only IRC for the rest of a visit when the network changed (Wi-Fi to mobile data, a
  short dropout) at the moment chat was subscribing: the next connection subscribes again, so Shared Chat events and
  your own channel's polls, predictions and redemptions keep coming.
- With "Event cards" off in Settings › Chat, a sub or resub with a message that was already shown among the earlier
  messages could crash the app after chat reconnected. It's now shown once.
- "Blocked terms & bans" on your own channel: tapping "Load more" twice in the banned list could crash the app.
- An emote tapped in a video's chat replay no longer opens its info sheet later, on the next channel you open.
- A link in chat without `https://` in front that has another address inside it
  (`web.archive.org/web/2020/https://…`) now opens.
- After switching accounts, the moderator tools of a channel the new account moderates could be missing for a few
  minutes when the account before moderated no channel.
- Favorite and recently used emotes keep being saved after one failed write (a full disk), instead of not at all
  until the app restarts.
- Watch streaks: a stream you watch in the app is noted as watched even when the check ten minutes in fails (a
  short dropout): it is asked again each minute. Before, such a stream could later be reminded about or lurked
  although you had watched it.
- Channel points: the bonus is claimed once when it is announced twice, instead of leaving "claim failed" under the
  chat; the notes about points that couldn't be read or claimed go away once it works again.
- Watch streaks: a streak kept by a background lurk is noticed as soon as Twitch pays its bonus. Before, the app
  listened for it only while a stream played in the app itself, so a lurked stream stayed "not confirmed" and was
  checked (or lurked) again.
- Watch streaks: a background save of a missed stream that is cut short because Android ended the app (or the app
  was updated meanwhile) is tried again on the next check, or you are told. Before, it stayed "missed" with no
  further try and no notification.
- Auto-lurk: a lurk ends as soon as its stream is over, instead of keeping its place and its notification until
  its time was up; the next channel in line starts right away.
- Drops: the Drops window can no longer crash when Twitch lists a campaign, a drop or a reward twice.
- Battery: with "Report watched minutes" on, the app no longer wakes up every second while nothing plays.
- Backup & restore: a restore is only put in place once you confirm it. Before, closing the app while the question
  was showing restored the picked file at the next start anyway; and a backup file that breaks off halfway no
  longer leaves part of itself waiting to be restored.
- Login: after logging out (or Twitch ending the login) the login screen offers the login again instead of showing
  a spinner; back from guest mode it starts over too.
- Login: waiting for the approval goes on when Twitch answers a check with a server error or "too many requests",
  instead of ending the login with an error.
- A stream no longer waits forever to start when the stored twitch.tv login can't be read.
- Logging out no longer waits for Twitch to answer before the TV login is gone from the phone, and a TV login
  refreshed in that very moment doesn't come back.
- Login: the app no longer logs you out by itself when a screen is closed in the very moment the login is being
  renewed with Twitch (the renewed login was thrown away half-way, and Twitch accepts each renewal only once).
- A stored login that can't be read at all shows the login screen instead of an endless loading screen.
- Logging out (or logging in with another account) while a background lurk runs no longer leaves that lurk's
  minutes in the watch streak records of the next account.
- Settings › Scripts: a script list that isn't valid JavaScript no longer switches off your other rules for the
  same pages, and saving rules while lists are still downloading keeps the rules you just saved.
- A stream that was stopped on purpose (leaving the app or closing the picture-in-picture window with "stop" set,
  the data saver) no longer starts playing again by itself when the network comes back, when a retry that was
  waiting runs, or when the ad blocker changes copies or finishes a break.
- Opening another channel while the app was fetching a fresh link for the last one no longer puts the last channel
  back; a second player still loading a copy of the old stream is thrown away instead of taking over.
- A retry after a playback error is dropped when the stream was already loaded again meanwhile (Try again, another
  channel), instead of interrupting it.
- A catch-up speed limit of 1.01 (Settings › Playback) no longer makes the stream reload each time it falls behind.
- With ads filled by a backup copy, one failed check of the main stream no longer throws playback back into the
  ads; it takes three in a row, or Twitch saying the stream is gone.
- The ad blocker no longer keeps fetching the backup copy's playlist while the stream is paused, stopped or over
  during an ad break.
- Multi-view: a tile that was stopped (the notification's Stop, leaving the app set to stop, the data saver) no
  longer starts again by itself when its ad break ends, a backup copy is found or its stream comes back.
- Multi-view: two changes made at almost the same moment (removing two streams, adding one while a raid is
  followed) no longer undo each other.
- Multi-view: an ad break no longer shifts a tile's latency target for its duration.
- Following and Browse: pulling to refresh while a load was running could end the "refreshing" sign of the new
  load early (the cancelled one switched it off).
- Browse: a stream Twitch lists twice among the top streams no longer crashes the grid.
- Battery and data: the home lists are no longer reloaded every two minutes while the app is in the background
  (a stream or a lurk keeps it running), and a channel's title, category and viewer count are only read while its
  screen is shown and the app is on screen.
- Opening the app from Recents after it was closed (or after the phone restarted) no longer opens the link or
  notification it was first opened with again.
- Two quick taps on a video or clip no longer open two players on top of each other.
- Browse: a stream Twitch lists twice in a tag's results no longer crashes the grid.
- Settings search now also finds: pure black, the sans serif and handwriting fonts, the daily data limit and data
  use, chat highlights and filters, chat text size, 7TV / BetterTTV / FrankerFaceZ, the auto-lurk list, favorite
  channels, stream alert lists, the update token and the backup page.
- A channel's page: Videos and Clips load the next 20 when the end of the list shows, instead of reading every
  page there is as soon as the tab opens.
- Stream manager: ending a poll, or locking or resolving a prediction, while votes are coming in no longer
  reports an error although it worked.
- Stream manager: a channel Twitch lists twice among the followed live channels no longer crashes the Raid tab;
  two taps on "Cancel raid" no longer show an error.
- Settings › Scripts: tapping Save while a script list was still downloading, then leaving Settings, could lose the
  edited list addresses. Both texts are now stored at once, before anything is downloaded.
- Watch streaks: when a channel went offline about ten minutes after you opened it and came back a little later, the
  new stream could be noted as watched although it had only just started.
- Watch streaks: a background save that finished while a check was running could be taken as failed and played again.
- Logging out while the Android TV login was being renewed could leave that login stored on the phone.

### Security
- Settings › twitch.tv login: leaving the sign-in page always removes what it stored, also when you leave while
  the sign-in is still being checked.
- Only web links (http, https) are handed to the browser.
- The integrity token test: a token forgotten at logout (or when the test is turned off) is no longer written back
  by a save that was still on its way.
- The web views for the login and for the integrity check have no access to the phone's files or to other apps'
  content.

### Developer
- The Twitch presence page's web view has file and content access switched off, like the login pages.
- The go-live check's and the updater's debug log lines name the kind of failure, not its message.
- The debug log no longer carries a channel name or an error's message from the chat log service, `/me`, Chat
  Identity, chat replay and the watch streak count lines.
- `ChatNetworkWatcher.acquire` / `release` are synchronized: a chat ending on one thread while another started on a
  different one could unregister the new network callback and leave the old one registered.
- `EventSubClient.createAll` skips entries whose session is gone or which aren't wanted any more, before the request
  and when it fails.
- Debug log: the minute-watched and after-stream lines no longer name the account or the channel (the channel's ID
  where one is needed).
- Bonus claim on Twitch's page: the hidden web profile is wiped also when the claim is cancelled while signing in
  or the web view can't be made.
- Debug log and reports: the piece of a server's answer that a JSON parse error quotes is hidden; a script list
  that didn't load logs its status only (the error's text named its address); the integrity line names no channel;
  the login result is spelled out (a class name is a letter in release builds).
- The debug report is put together off the main thread; the login's refresh and validation log lines carry the
  status or the kind of failure, not the error's text.
- The debug log no longer includes the text of a playback error's cause or of a video's loading error (class names
  only).
- The debug log lines for a failed Moderation tab check, a failed avatar lookup and a failed channel page read no
  longer carry the error's text.
- Tapping Retry on a channel while its lookup is still running no longer starts a second one.
- The TV-login approval page only keeps twitch.tv addresses inside the app.
- The debug log line about an integrity check for playback no longer names the channel.
- One `Player.stoppedOnPurpose`, `appOnScreen()` and `DebugLog.kind(e)` instead of a copy at each use; the
  counters that guarded the loading flags in Browse and Following, and the count of emote info hosts, are gone.
- The debug log's `/me` line names the outcome in release builds too (it showed a shortened class name).

## [1.8.38] – 2026-12-21

### Added
- Favorite rewards: tap the star on a reward to make it a favorite in that channel, and turn on **Favorites only** to see just those. Each channel keeps its own favorites and its own switch.
- Moderators can hide the pinned message above chat with its × button. It's hidden only for you and stays pinned for everyone else; Undo brings it back, and a newly pinned message shows again.

### Changed
- Pronouns now show only on user cards by default. Turn on Settings › Chat › Pronouns in chat to see them before names in chat too.

### Fixed
- Logging out, or another account logging in, now also ends the Android TV login, so it doesn't stay on the phone.
- An Android TV login that Twitch no longer accepts (expired and not renewable) is dropped instead of showing as connected.
- Watch stats keep the last minute's time when they're turned off.
- Settings backups leave out schedule reminders, which a restore couldn't bring back as notifications.

## [1.8.37] – 2026-12-21

### Added
- Settings › Data saver shows what the app used today and this month, on mobile data and on Wi-Fi, and offers a
  daily mobile data limit (250 MB to 10 GB): once it's used up, streams play in the lowest quality, audio only or
  stop, until midnight or Wi-Fi. A note says so when it happens.
- Remind me: a bell on scheduled streams (Following › Activity and the channel page's schedule) posts a notification
  when the stream is due to start. Streams starting within the hour say "Soon · in 25 min".
- Follow categories: the pin on a category's screen puts it in a "Your categories" row on Following, and its bell
  adds it to the category alerts (a notification when a followed channel plays it; needs go-live notifications on).
- The streak chip under the player shows a ring for the minutes watched here while the stream isn't counted yet,
  pops a flame and says "Streak kept!" for a moment when Twitch confirms it, and gets a small dot when Twitch offers
  to share the streak.
- In landscape with chat hidden, the streak chip sits under the stream info over the video (tap for the sheet).
- When Twitch calls the twitch.tv login expired, the start screen says so with a one-tap "log in again", and the
  note in chat has a Log in again button. Logging in again in the app renews the twitch.tv login too.
- Tap the streak chip for a watch streak sheet: the count, what the status means and what to do, when Twitch paid
  the bonus, switches for the watch streak and auto-lurk lists, and Share when Twitch offers it.
- Translate a chat message: hold it and tap Translate. It opens in Google Translate's pop-up over the app (or DeepL
  or another translation app on the phone); the text goes only to that app.
- Pronouns: chatters' pronouns from pronouns.alejo.io (the ones set for Chatterino and 7TV users) show small before
  their name in chat and on their user card. Settings › Chat › Pronouns turns it off; only usernames are sent.
- TV login (Settings, under the twitch.tv login): approve the app as an Android TV device once, and follows, bonus
  claims, redeems, cheers and drop claims are tried with that login first. Twitch doesn't ask its TV app for the
  integrity check that refuses them now, so they may work without opening Twitch's page; if Twitch refuses, the
  app goes the usual way. Same account only, stored encrypted, never in backups.
- Watch stats (home ⋮ › Watch stats): time watched in the app over 7 days, 30 days, this year or all time, days
  watched and the longest run of days in a row, by day of the week, most watched channels and top categories (tap
  to open them), and a recap to share. Counts the player, mini player, multi-view and background lurks; kept on the
  phone only, with a switch and Clear.
- Tablets and foldables: held upright on a wide screen (600 dp and more), the channel puts chat beside the video with
  the stream info under it. On very wide windows (840 dp and more, a tablet or unfolded foldable on its side) the
  start screen stays beside the open channel; a channel tapped there takes the current one's place.

### Changed
- The watch streak under the player is now one coloured chip with the same status as on Following: kept (green,
  only once Twitch confirmed this stream), not confirmed or saving (amber), at risk or missed (red), with the count.
  Before, it said "kept" for 12 hours after a bonus, so a second stream the same day looked safe when it wasn't.
- Browse › Recommended now starts from the categories you watch most in the app, then those your live follows are in.

### Fixed
- Logging in with another account after Twitch ended the previous login by itself (expired or revoked) no longer
  keeps the previous account's twitch.tv login, watch streaks, follows and lurks: they are cleared first, as at a
  logout. Before, a login approved in the browser could cheer, follow and play ad-free as the old account.

## [1.8.36] – 2026-12-21

### Changed
- One login is enough: logging in inside the app now also keeps that twitch.tv sign-in for ad-free viewing with
  Turbo or subs, Bits, subscribing, follows, channel points and drops. The "also use this twitch.tv login" checkbox
  is gone, and Settings › twitch.tv login is only needed after logging in through the browser (or with an older
  version). The sign-in is kept only when it belongs to the account that approved the login.
- Turbo and subs play without ads whether or not Block ads is on; the login screen and Settings now say so.

### Fixed
- Opening a channel again (often your own) no longer crashes the app. When the channel was already known, its page started chat before it had finished setting itself up.

### Developer
- The app logo is now in the repository (`docs/logo.svg`, `docs/logo.png`, drawn from the launcher icon) and shown at the top of the README.
- The README lists the newer features: Bits & subs, Gigantify, floating chat buttons, drops and drops farming,
  multi-view chat extras, advanced go-live notifications, the fuller OBS remote, the intro and tips, and the update chip.

## [1.8.35] – 2026-12-21

### Added
- Floating Rewards and Bits & subs buttons over a channel's chat. They show their names for the first seconds, then
  shrink to icons, and sit clear of the newest messages (below them while chat is short, else at the top). The
  points bar above chat keeps its balance and diamond buttons as before.
- Long-press a floating button (or Settings › Chat › Floating rewards and Bits buttons) to move them into the bar
  above chat; a dialog says where they went and what each one does there, with Undo.

## [1.8.34] – 2026-12-21

### Added
- Bits & subs: a diamond next to the channel points balance (twitch.tv login) shows your Bits and lets you cheer in
  the channel with a message, after a confirmation. **Get Bits**, **Subscribe** and **Gift subs** open Twitch's own
  checkout in the app, signed in for that page only.
- The power-ups tab uses **Gigantify an emote** in the app: pick one of your emotes, add a message, and pay its Bits
  price. Message effects and on-screen celebrations still open Twitch's page.

## [1.8.33] – 2026-12-20

### Added
- The "Link your account" drops reminder has two more choices: "Remind me later" skips every link reminder until the app starts again, and "Don't remind me again" (after a confirmation) turns them off. The Drops window's settings have a "Remind me to link accounts" switch to turn them back on.

## [1.8.32] – 2026-12-20

### Changed
- Ultraviolet is now licensed under the GNU General Public License v3.0 (see `LICENSE`).
- A new version no longer opens a dialog over the app: a small "Update" chip shows at the top right instead, and
  shrinks to an icon after a few seconds. Tap it for the release notes and Update / Skip / Later; its × puts it off
  for a day. Tapping the update notification still opens the release notes straight away.

### Fixed
- Drops of a campaign whose game account isn't linked no longer keep coming back as "ready to claim" (the app tried to claim them, Twitch refused, and they reappeared). The app now reminds you to link the account, with a choice to hide that campaign's drops; hidden ones stay out of the Drops window, the bar under the chat and the menu count until the account is linked, or until "Show hidden campaigns again" in the Drops window.

### Developer
- The repository shows a Sponsor button and a README "Support" section linking to the ShorkSeven Twitch channel.

## [1.8.31] – 2026-12-20

### Added
- **Multi-view chat:** the chat box has the emote picker and emote suggestions, with the emotes of the channel you
  are writing to (its 7TV, BTTV and FFZ emotes and your Twitch emotes there).

### Changed
- **Emote suggestions** also find a word inside a name ("wait" for KEKWait, "jam" for catJAM) and, from three
  letters, any part of it, with the best matches first: the whole name, then names starting with what you typed,
  then a word inside the name, then anywhere. After `:` and in the picker's search, the starts of several words
  ("fgm" for FeelsGoodMan) and letters in order ("kkw" for KEKW) match too.

### Fixed
- **Emote suggestions:** typing after `:` could freeze the chat box for a moment (or longer) when a channel had an
  emote whose name is many one-letter words, such as `a_b_c_d_…`; such names are now matched in an instant.

### Developer
- Removed code nothing used: the Helix chatters request (`getChatters`, `Chatter`, `ChattersPage`),
  `QualityLimits.bestVariant`, unused imports and the unused Compose `ui-tooling-preview` dependency.

## [1.8.30] – 2026-12-20

### Changed
- Settings backups leave out user scripts (Settings › Scripts). They run inside twitch.tv pages where you are signed
  in, so a backup file from someone else could have carried in scripts that read your twitch.tv login. Add them again
  by hand after a restore.
- Debug reports also hide GitHub tokens and web tokens (JWTs, Twitch integrity tokens).

### Fixed
- Claiming the channel points bonus, redeeming a reward, sharing a watch streak or changing chat identity no longer
  closes the app when the network drops at that moment (or the data saver cuts it, or Twitch answers with a broken
  page): it shows as a failed attempt.
- A background task that fails no longer takes the whole app down: it ends alone and goes to the debug log.

## [1.8.29] – 2026-12-18

### Changed
- **Watched minutes:** one counter now reports the minutes of the main player, multi-view tiles and background lurks,
  and credits at most two channels at once across all of them (what you watch first, then the lurks). Before, each
  player reported on its own and only the multi-view kept to two.
- **Notes over the player** keep clear of the controls by their measured height instead of a fixed guess.
- **OBS remote** loads its state in one go on connecting (faster over a VPN or a remote OBS), and no longer asks OBS
  twice after a scene, studio-mode or transition change.
- **Drops:** the bar under a channel's chat stops asking Twitch while the channel screen isn't shown.

### Fixed
- **Drops:** turning *Farm drops* (or auto-lurk) off now ends a drops lurk at the next check, even with both lurk
  lists empty; before, it could keep playing in the background for up to an hour.
- **Multi-view chat:** moderators now see a channel's pinned message, and streamers their own polls and predictions,
  in the multi-view (they were left out there because the single-stream screen shows them elsewhere).
- **Updates:** tapping *Install again* no longer shows the new install as failed or cancelled.
- **Whispers, Drops:** switching accounts while Twitch's history or drops inventory was loading could show (and save)
  the previous account's data.
- **Load earlier messages:** a chat log service that sends a whole day at once no longer skips part of that day.
- **Drops:** times in the Drops window and box art use the app's usual format and size; whisper times follow the
  Settings › Date and time choice.

### Developer
- Drops reads its inventory and the campaign dashboard at once; a burst of claims ends in one inventory read.
- Removed copies: GQL response parsing (DropsGql uses ViewerGql's), drop note texts, chat log row decoding, box-art
  sizing (`sizedBoxArt`), the tips switch (uses `SwitchRow`); dropped unused fields (`EarlierChat.source`).
- `WatchReporter.track()` is the one registry for players that can earn watched minutes; `watching` tells Drops
  whether anything plays.
- `ViewerCards` (load, block) and the card's header, facts and history parts are shared by the single-stream and
  multi-view chats.
- `HiddenWebView.attach`, `canPostNotifications`, `NotifyPrefs.inQuietHours` replace copies in several files.
- A drops lurk's campaign is stored on its lurk session (`Session.tag`), not in a side map.

## [1.8.28] – 2026-12-17

### Added
- **Load earlier messages** at the top of a channel's chat: 200 older messages per tap, first from what the phone
  kept, then from a public chat log service (logs.ivr.fi by default; any justlog / rustlog address can be set in
  Settings › Chat history). Only channels that service logs have older chat there.
- **Settings › Chat history:** how many earlier messages a channel opens with (150, 300, 500 or 800), how long the
  phone keeps chat (7, 30 or 90 days), and the chat log service (on/off and its address).
- **Drops:** *Farm drops with auto-lurk* in the Drops window. While auto-lurk is on and a lane is free, the app lurks a
  live channel that earns a drops campaign you've started (the one ending soonest first) and swaps a channel that
  doesn't earn it for another. Watch streaks still come first.
- **Drops:** a Drops window (home menu › Drops, with a count of what's new) shows your Twitch drops campaigns in
  progress with a progress bar for every drop, drops ready to claim (**Claim**, **Claim all**), other running
  campaigns with a shortcut to their streams, rewards received, and a list of recent drop events. Needs the twitch.tv
  login.
- **Drops:** while a stream plays, drop progress updates live and an earned drop is claimed by itself (can be turned
  off). A claimed or ready drop shows as a card in that stream's chat and as a notification (each can be turned off;
  quiet hours apply). A bar under the chat shows the drop the stream is earning now, with minutes and **Claim** once
  it's earned.
- **In-app updates** (Settings › Updates): the app looks for a newer release on GitHub when it opens and once a day,
  shows what's new, and on *Update* downloads the APK, checks its SHA-256 against GitHub's and hands it to Android's
  installer. *Later* puts the offer off for a day, *Skip this version* until a newer one is out; betas are optional.
  No account or token needed; an optional GitHub token (kept encrypted, left out of backups) raises GitHub's limit on
  checks. Obtainium keeps working as before.
- **Multi-view chat:** tap a name for the viewer card (as in a single stream's chat, without the moderator tools),
  and each channel's polls, predictions, hype trains and pinned message now show above the chat.
- **Notifications › Advanced:** go-live notifications for *All channels* or *Favorites only*. Mark a favorite on its
  channel screen (⋮ › *Favorite for notifications*; its bell then rings). Favorites are announced first, with their
  own notification type that pops up on screen by default and can get its own sound (*Favorites' sound and
  vibration*), and can break through quiet hours' "No notifications".
- **Notifications › Advanced:** categories that hold back a go-live notification (e.g. Just Chatting), and *Don't
  repeat a channel within* 1, 3 or 6 hours, so a stream that drops and restarts isn't announced twice.
- **OBS remote:** studio mode (pick the preview, then **Transition**), choosing the scene transition and its
  duration, showing and hiding the sources of a scene, the replay buffer (start, stop, **Save replay**) and a volume
  slider for each audio input.
- A short intro on the first start: five swipeable pages on the start screen, watching, chat and settings. Skip
  ends it; Settings › Appearance › Show the intro again brings it back. Existing installs don't get it by surprise.
- Tips at the end of the Following and Browse lists: one per app start, with Next tip and Hide tips. Turn them on
  or off in Settings › Appearance.
- **Whisper history:** the whispers window now shows your earlier whispers, as twitch.tv's inbox has them, not just
  the ones sent or received while the app runs. Opening the window reads your newest 50 conversations; opening one
  reads its newest 100 whispers, and *Load older whispers* at the top goes further back. Needs the twitch.tv login in
  Settings (the official API has no whisper history). Message times show between whispers more than an hour apart.

### Changed
- A channel opens with 500 earlier messages instead of 150, and recent-messages is asked for as many (it keeps up
  to 800).
- The phone keeps up to 10,000 messages per channel (was 3,000) for 30 days (was 7), 150,000 in all.
- The stream's chat keeps 2,000 lines instead of 500 before trimming the oldest, plus whatever was loaded with
  *Load earlier messages*; the multi-view chat keeps 1,000 lines and opens with up to 300 earlier messages.
- **Creator support:** the one-time question now offers both lurking the creator's channel and following it on
  Twitch (when logged in and not following yet), each with its own tick box. Settings › Creator support has a
  **Follow** button too.
- **Integrity check:** the hidden Twitch page that makes the integrity token for follows, claims and redeems is now
  attached invisibly to the app's window while the app is on screen, so the phone doesn't slow it down and the
  token is more likely to arrive in time.
- The phone keeps up to 100 conversations with 500 whispers each (was 50 with 200).

### Fixed
- **Drops:** a drop could be claimed twice when "Claim all", auto-claim and the bar under the chat claimed it at the
  same moment; drop and whisper bookkeeping no longer risks breaking when it is touched from two places at once.
- **Load earlier messages** no longer fails on the first taps in big channels: the chat log service can take 20 s
  or more there, so it now gets 45 s, and a tap that still runs out of time keeps its progress for the next one.
  Fewer requests are needed to find where older chat starts. Failures are written to the debug log.
- **Multi-view:** with *Report minutes watched* on, up to two tiles (the ones you hear first) now report their
  watched minutes like a single stream does, so drops, watch streaks and channel points progress while you watch in
  multi-view.
- A message pinned by a moderator now sits above the chat instead of over it, so it no longer hides the chat's
  top lines or the "Load earlier messages" button.
- The "Watch N together" button no longer covers the text of Settings rows: it is hidden on the Settings page.
- The "Ad break skipped · backup stream" note (and "Watching ads to support") now sits above the player's bottom
  controls instead of under the volume slider and buttons.
- The "Ad break blocked" note no longer runs into the play/pause button (it takes the middle of the picture while
  the break is cut out) or, in landscape, into the stream title and tags.
- The "Reconnecting…" pill keeps below the stream title and tags in landscape, and the player's notes keep clear of
  the camera cutout like the controls do.
- Multi-view tiles: the backup-stream note and the connection/latency note no longer overlap on narrow tiles.
- **In-app updates:** Android 12 and newer now install an update without asking each time, as intended (the app
  was missing the permission for it, so Android always asked).
- **In-app updates:** if Android's confirmation went missing (its notification swiped away), the update dialog no
  longer stays stuck over the app: it can be closed, and *Start the install again* restarts the install.
- **In-app updates:** after an update a notification offers to open the app again (Android closes the app to update
  it and doesn't reopen it; the old text said it restarts by itself).
- The update dialog no longer opens on top of the one-time creator support question; it waits until that is answered.

### Developer
- The README shows screenshots of the main features.
- Android lint passes again: multi-view checks the notification permission before updating its notification, and
  the downloads list opts in to Media3's unstable download states.

## [1.8.26] – 2026-12-14

### Added
- The mini player says when an ad break is blocked, with the seconds left, instead of just freezing.
- Moderation: in your own channel, the "Blocked terms & bans" sheet also lists your VIPs and moderators, with a
  button to take the role away.
- **Creator support** (Settings › Creator support): let the app lurk its creator's Twitch channel (ShorkSeven) in the
  background while it is live, muted and in the lowest quality like auto-lurk, optionally with priority (ahead of the
  auto-lurk list; streaks still to keep come first). Works with auto-lurk on or off. The channel is followed by its
  Twitch ID, so a name change doesn't lose it. About a week after the app is first opened it asks once whether to
  turn this on; it's off until you say yes.

### Changed
- The "unknown command" reply lists every command the app knows (/me, and /raid, /vip, /mod in your own channel).

### Fixed
- Downloads resume after Twitch's playlist token ran out (after a restart, a lost connection, or started again
  after failing): the playlist address is asked for afresh each time.
- Night mode starts fresh after a seek instead of holding a loud passage's low volume into a quiet one.
- Tapping a whisper notification when the app wasn't running opens that conversation, not only the list.
- Mention alerts while away now also notify while the stream is in picture-in-picture, where chat is out of sight.
- Category and title alerts match title words as whole words, like chat filters: "art" no longer matches
  "Starting soon". `*` stands for any letters (`drop*` matches "drops" and "dropping"); `/.../` is a regular expression.

### Developer
- Downloads: the download index (a database) is read off the main thread; the list polled it there every second.

## [1.8.25] – 2026-12-14

### Added
- Night mode for the player's sound (player menu › Night mode, the moon in the mini player, a multi-view tile's
  menu): a compressor that tames loud moments and lifts quiet speech, so a stream stays clear at a low volume
  without blasting. Silence and room hiss aren't lifted. One switch for every player, kept across launches; in the
  multi-view each stream is compressed on its own and still goes to the ear picked for it.

### Fixed
- The "Live now" widget no longer risks updating itself in an endless loop when the app has no other background
  work scheduled (a known Android quirk with WorkManager and widgets).
- Multi-view: "Try again" on a tile that gave up after repeated errors gets the full set of retries again instead of
  failing at the next hiccup; a tile whose stream ended is no longer restarted when the network or the data saver
  comes back.
- Whispers are saved one write at a time, so two whispers at once can't corrupt the saved conversations.
- A failed or not yet started download no longer stands in for the video: it plays from Twitch as before.
- A chat filter line of only `*` no longer hides all of chat; text typed into chat filters or category alerts is
  saved even when Settings is closed right after typing.

## [1.8.24] – 2026-12-14

### Added
- Category and title alerts (Settings › Notifications, with go-live notifications on): get notified when a followed or saved channel that is live plays a chosen category, or has a chosen word in its title or tags (e.g. "drops", "subathon"). Works for channels whose go-live bell is off, so you can hear only about what matters.
- Continue watching: past broadcasts and videos you started and didn't finish show in a row on top of the Following › Live list, with how far along each is and the time left. Tap to resume where you left off; ✕ takes one off the row.
- Landscape: the stream info over the video now has Follow / Following, the go-live bell and the channel menu (channel page, chat search, mute, open in browser) next to the tags, as in portrait.
- Mention alerts while away (Settings › Chat, off by default): a notification when someone @mentions or replies to you in a channel that plays while the app is out of sight (in the background, the mini player or auto-lurk). One notification per channel with its last few mentions; tap to open the channel.
- Offline downloads: save a past broadcast or video on the phone from the gear menu in the video player (360p to 1080p), then watch it without a connection. Home ⋮ › Downloads lists them with progress and size, and deletes them. Downloads run in the background with a progress notification and resume after a restart.
- Quick Settings tile for auto-lurk: add "Auto-lurk" to the notification shade's tiles to start or stop it without opening the app. It shows whether auto-lurk is on and how many channels it is lurking.
- Whispers: read and send Twitch whispers in the app. Open them from the home screen's ⋮ menu (with the unread count) or the Whisper chip on a user card; a whisper that arrives while the app is open or playing posts a notification. Twitch offers no whisper history, so conversations are kept on the phone from now on. No new login needed.

### Changed
- Faster app start and smoother scrolling in chat and lists after an update: the app now ships a baseline profile, so Android compiles the start screen, channel screen, chat and player code ahead of time instead of interpreting it at first.
- Streams start faster after the app was closed: the connection speed measured on Wi-Fi and on mobile data (up to 12 hours ago) and the latency level learned in the last 30 minutes are kept across launches, so the first stream starts at the right quality instead of guessing.

### Developer
- `app/src/main/baseline-prof.txt` (hand-written rules) and `androidx.profileinstaller`, which installs it on sideloaded (Obtainium) installs.
- Removed 29 unused imports and one unused string (`saved_offline`).

## [1.8.23] – 2026-12-13

### Added
- **Your own chat highlights and filters** (Settings › Chat › Highlights and filters): highlight messages with your words or from chatters you pick (they look like mentions of you), and hide messages with words or from chatters (bots, spoilers) without blocking anyone on Twitch. Whole words, `*` wildcards and `/regular expressions/`. Works in the multi-view chat and on chat history too.
- **Search chat** (channel screen ⋮ › Search chat): searches the channel's chat kept on the phone (up to 3,000 messages), newest first; all words must match, and `from:name` keeps one chatter's messages.
- **Moderation: blocked terms and the banned list.** The mod bar's "Blocked terms & bans" opens both: add or remove blocked terms (moderators too), and in your own channel see who is banned or timed out, by whom and why, and unban them.
- **The user card says when someone is banned or timed out** (until when, by whom) in your own channel.
- **`/raid`, `/unraid`, `/vip`, `/unvip`, `/mod` and `/unmod`** in your own channel's chat box. VIPs and moderators need two new permissions, asked for at the next login (no "log in again" banner; the command says so if they're missing).
- **Pure black** (Settings › Appearance, under the dark-surfaces switch): true black behind screens and chat for OLED screens, instead of the tinted near-black.
- **Chat text size** (Settings › Chat): 80 % to 180 %, on the channel screen, the multi-view chat and replays.
- **Rewind** (player ⚙ › Rewind…): plays the stream's past broadcast, being recorded as it goes, from 1, 5, 15 or 30 minutes back or from the start, in the video player. The live stream pauses meanwhile and picks up at live when played again. Needs a channel that saves past broadcasts.
- **Settings backup and restore** (Settings › Backup & restore): save your settings and lists (saved channels, multi-view, streak and auto-lurk lists, muted channels, chat filters, emote favourites…) to one file, and put them back from it on a reinstall or a new phone. Logins and passwords aren't in it.
- **Sleep timer** in the player's ⚙ menu and a multi-view tile's menu: 15 minutes to 2 hours, then the stream pauses (the multi-view stops). The menu shows the minutes left and turns it off. Background lurks for watch streaks aren't affected.
- **"Live now" home-screen widget:** up to six live channels you follow or saved, most viewers first; tap one to watch, ⟳ to refresh. It updates every 30 minutes and with each go-live check.
- **Launcher shortcuts:** long-press the app icon for the channels you watched last.

### Changed
- **Multi-view tiles are as sturdy as the single stream:** no network, an expired stream link or a broken stream are worked through the same way (with "No connection" / "Reconnecting…" on the tile and Try again once it gives up), Twitch's timestamp jumps after a streamer reconnects are corrected for, and the latency target learns from how late the video arrives. Each tile shows its latency in a corner.

### Fixed
- **Settings says when the twitch.tv login has expired.** When Twitch refuses it as expired while starting a stream, the twitch.tv login card shows it and offers Log in again.
- **Logging out stops background lurks and a running streak save**, which went on playing as the old account.
- **The mini player hears raids and the stream ending.** With Settings › Live events › Follow raids on, a raid opens the raided channel; a stream that ends plays out and the mini player closes, as on the channel screen.
- **Multi-view tiles follow raids and stream ends too:** a raided tile switches to the raided channel (with Follow raids on), an ended stream stops instead of retrying, and it loads again when the channel comes back live.

## [1.8.22] – 2026-12-12

### Changed
- Less network and battery use: the ad-break backup's token is only kept fresh while a stream actually plays (not while
  it's paused, stopped or offline), the multi-view refreshes titles and viewer counts only while it's on screen, a
  multi-view tile whose stream keeps failing retries less and less often (up to every 30 s), and the multi-view
  notification is only updated when what it shows changes.

## [1.8.21] – 2026-12-12

### Added
- Multi-view keeps playing when you leave the app or the screen turns off, with every stream it was playing and
  each one's ear. A "Multi-view playing" notification names the streams heard, brings the app back, and has Stop.
  It follows Settings › Picture-in-picture & background like a single stream: Keep playing (the default) leaves the
  heard streams as they are and drops the muted ones to the lowest quality; Lurk, Lurk with sound, Pause and Stop
  work as they do for one stream.

### Changed
- Multi-view: opening a channel from a stream pauses the multi-view as before, and it picks up again at live when
  you come back.

## [1.8.20] – 2026-12-12

### Changed
- Ad breaks play through more smoothly: the ad-free backup copy is kept ready all the time (its token renewed in
  the background), and the first playlist of a break waits a moment for it instead of running dry, so the stream
  no longer pauses briefly when a break starts.
- No more dark overlay over the stream during an ad break. When nothing could replace the ads and the picture
  stands still, a small note at the top says how long until the stream is back (the "watch the ads" button comes
  with the controls). The "backup stream" label only shows with the controls.

## [1.8.19] – 2026-12-11

### Developer
- **Cleanup of the recent multi-view and rewards work.** "Split ears" saves the multi-view in one write instead of one
  per stream (now a tested pure function in `MultiStreams`); a redemption's reward state is applied by one helper that
  reuses `epochMillis`; the saved-redemptions store reads its preferences once when trimming. No change in behaviour.

## [1.8.18] – 2026-12-11

### Fixed
- Channel point rewards: a reward on cooldown no longer turns into "Sold out for this stream" a moment after its
  countdown starts (Twitch reports a resting reward as out of stock). The countdown now runs to its end, and "sold
  out" shows only when its limit per stream is really used up.

## [1.8.17] – 2026-12-11

### Added
- Multi-view: hear several streams at once. The speaker icon on a stream adds it to what you hear or mutes it
  (tapping the stream itself still plays only that one).
- Multi-view: put a stream in one ear. A stream's ⋮ menu has Both ears / Left ear only / Right ear only (the
  stream's two channels mixed into that ear), and with two or more heard, "Split heard streams left / right"; an
  L or R badge on the stream shows where it plays. Kept with the multi-view across launches.

### Changed
- Channel point rewards: cooldowns, sold-out and paused rewards now update in the list as they happen (another
  viewer redeeming a reward starts its countdown right away), not only when the list is read again.
- Your own redemptions count toward a reward's per-viewer limit wherever you made them (Twitch's page, another
  device), and are remembered after closing the app, so a used-up reward stays marked until the stream ends.

### Fixed
- With the keyboard up, the chat now always shows the newest message. Before, it could stay hidden under the message
  box until another message arrived (in busy chats, the chat stopped keeping up with the keyboard after the first
  message).
- Opening a twitch.tv link from another app (or a notification) while Ultraviolet is open no longer restarts the
  app and ends the stream that was playing: the channel opens on top of what's there.
- Rewards: a redemption counted from Twitch's live events before the rewards sheet was first opened no longer
  wipes what the app remembered about this stream's redemptions and refusals (own limits, rests).

## [1.8.15] – 2026-12-11

### Changed
- Channel point rewards show up front when they can't be redeemed, greyed out with the reason, instead of only after
  a tap ends in Twitch's error: paused, sold out for this stream, **your own limit for this stream used**, resting
  (with a countdown), not enough points, or (offline) probably only while live. Rewards you redeem rest at once for
  their cooldown, Twitch's refusals are remembered for the stream (also after leaving and reopening the channel), and
  the open sheet re-reads Twitch's list every 20 seconds, so rests started by other viewers show too.
- Typing in chat: the stream info, chat banners and pinned message fold away while the keyboard is up, so more of
  the chat is in sight; the video stays as it is.

### Fixed
- Opening a Twitch link from another app (a clip on Reddit) no longer opens a second copy of Ultraviolet inside that app; it goes to the one you have open.
- Picture-in-picture with a sheet or dialog open (rewards, a user card, an emote's details, clip): the sheet no longer covers the PiP window. It comes back when you return to the app.
- The newest chat messages slid out of sight under the message box when the keyboard opened (until the next
  message came in). The chat now stays on its newest line whenever it shrinks while you're following it.

## [1.8.13] – 2026-12-10

### Added
- Home screen menu (⋮ next to your profile picture): **Start auto-lurk** / **Stop auto-lurk**, so the background lurk
  starts right away without opening a channel.

### Changed
- Auto-lurk plays up to **two channels at once** (Twitch credits at most two channels watched at the same time; one
  while you watch a stream in the app), watch streak channels first. Lurks have players of their own, so they keep
  going while you use the app, and a streak lurk now ends once the picture has actually played long enough (buffering
  doesn't count).
- Lurked minutes are reported to Twitch like the app's own player (Settings › Watch streak › Report minutes watched).

### Fixed
- Watch streaks: a stream that started and ended between two checks (Android delays background checks while the phone
  sleeps) was never noticed, so its streak was never saved. It is now found from its past broadcast.
- A missed streak whose background save couldn't start right then (the lurk busy, low battery…) was given up on after
  one try. It is now tried on every check until 3 hours before Twitch's window closes, and a save that didn't play
  through is tried again.
- After a save, the app asks Twitch again and saves once more (up to 3 times) while the streak is still suspended,
  until Twitch says it's kept.

## [1.8.12] – 2026-12-09

### Fixed
- Watch streaks: a stream still to keep now takes over from an auto-lurk by turns; a stream that can't be played no longer holds up the others; no background lurks in quiet hours (as the auto-lurk dialog says); auto-lurk-list channels are only checked while auto-lurk is on.
- Watch streaks: a stream watched in the app that Twitch didn't count is now found and saved by the background check; a failed Twitch read no longer erases its earlier answer; clips of a later, unseen stream aren't used to save a missed one; a clip watched at another speed counts.
- Watch streaks: the missed-stream and saving notifications say "clip" when there is no past broadcast; a reminder is no longer lost when a check is cut short.
- Player menu: "Add to multi-view" lines up with the other items.
- Watch streaks: a background lurk or save no longer gets stuck when the player won't connect; a stream that can't be played no longer cuts the running lurk short; a stream taken over in the app is no longer stopped by the background check; clips made after the app last saw a missed stream live are tried too; a failed quick re-check no longer delays the next one; the saving notification keeps the running save's channel and kind.

## [1.8.11] – 2026-12-09

### Added
- An auto-lurk list, separate from the watch streak list: the headphones above a channel's chat put it on the
  auto-lurk list, the flame (was the bell) on the watch streak list. Both lists are in Settings › Watch streak.
- Missed streams without a past broadcast are saved by watching one clip of that stream to its end, which Twitch
  counts too: in the background, and with Save on the Following page. Only clips made during that stream are used.

### Changed
- Following page: the watch streak no longer sits on the stream's picture, where it could collide with the viewer count or the channel picture. It now shows below the picture, beside the tags on a wide card and under them on a narrow one.
- Auto-lurk plays streams by priority: first those still to watch for the streak (the watch streak list first,
  the longest running first), each until it counts, then the auto-lurk list by turns, the one lurked least first.
  A lurk for a streak cuts a turn short, and the next lurk starts as soon as one ends. Stopping a lurk from its
  notification leaves that stream alone. Quiet hours no longer stop the background lurk, only reminders.
- With auto-lurk on, missed streams are saved in the background by themselves (also for the auto-lurk list).
- Dropdown menus are rounded panels in the app's theme with rounded rows; choice menus mark the current option with
  a tinted row and a check icon, and settings show their current choice as a pill with an arrow.

### Fixed
- Watch streaks: once a stream is over, Twitch is asked whether the streak is intact, suspended (missed, still
  savable) or gone. Channels watched elsewhere show as kept and channels whose streak is already lost no longer ask
  to be saved; the missed-stream notification and the background save skip both.

## [1.8.10] – 2026-12-09

### Added
- Watch streaks on the Following page: live channels show "Streak kept" (green, only once Twitch confirmed it), "Streak not confirmed" (amber: watched here, Twitch hasn't said so) or "Streak at risk" (red), with the count when known. With the twitch.tv login the app reads your streak count from Twitch, so it also finds streaks it didn't know.
- Missed a stream? Twitch keeps a streak of 3 or more if you watch 5 minutes of the missed stream's past broadcast within 24 hours. Such streaks are listed on top of Following with a Save button that opens that broadcast; channels picked for reminders also get a notification. Optional: "Save missed streaks by themselves" plays it muted in the background (needs the battery exemption, as auto-lurk).
- Hold the badge button next to the chat box to hide the message box; swipe up on the chat (or tap its handle) to bring it back.

### Changed
- Everything about watch streaks (reminders, the kept notification, auto-lurk, saving missed streaks, the minutes-watched experiment) is now on its own page: Settings › Watch streak.

### Fixed
- Saving missed watch streaks: when the background save can't play the past broadcast, you now get the notification instead of nothing; it keeps the phone awake while it plays, waits while you use the app or auto-lurk plays, and a stream that is only restarting isn't reported as missed.
- Watch streak status: a streak count that fell (or Twitch saying "no streak") no longer counts as kept or as a streak to save, a count read late no longer hides a missed stream, and Save no longer opens another stream's past broadcast.
- Watch streak reminders with more than 20 picked channels live at once: the extra ones were taken for offline.
- The missed-stream notification uses the channel's name and the app's time format, with the date when it isn't today.
- Clip and video links opened from other apps (a clip shared on Reddit) open in the app's player; before, the app just opened. clips.twitch.tv links can open in the app too (allow them under App info › Open by default).
- Saving missed watch streaks: a background save that failed right away could go untold; you now always get the notification.
- Following no longer shows a stream as missed during the first half hour after it ended, while it may only be restarting (as the notification already waited).

## [1.8.9] – 2026-12-07

### Changed
- Swiping down on the player minimises it even when the stream info or stats are swiped away; bring them back by tapping or swiping down on the line left under the player.

### Fixed
- Landscape: pulling the status bar and notifications down from the top edge no longer starts minimising the stream.
- Stream stats in narrow boxes (landscape, beside chat): words no longer break mid-word ("catchin / g up") and values aren't cut off ("1080…"); the texts get a little smaller instead, the same in every box.

## [1.8.8] – 2026-12-05

### Added
- Multi-view: ad breaks are filled with an ad-free backup copy of the stream, as a single stream's are (with Settings › Block ads and Keep playing during ads on). The tile keeps playing, with a small "Ad break skipped · backup stream" note; only when no copy is free of ads does it show the ad-break notice. The search starts as soon as Twitch announces a break.
- Multi-view streams use your twitch.tv login like a single stream does, so channels you're subscribed to (or all, with Turbo) play without ads there too.

## [1.8.7] – 2026-12-05

### Fixed
- Stream stats: when a box's second line wraps, a number stays with its unit ("target / 2.5 s" rather than "target 2.5 / s").

## [1.8.6] – 2026-12-04

### Added
- Multi-view chat shows the earlier messages of every channel when it opens (all together, in time order), and clip previews under messages with a clip link, as a single stream's chat does.
- Multi-view: while an ad break is being skipped in a tile, it says so ("Ad break blocked", and roughly when the stream is back) instead of staying black.
- Shoutouts show in chat (and the multi-view's chat), as on Twitch: a "Shoutout to …" card when the streamer or a moderator gives one. Tap it to open that channel (the stream when live, its page when not). Needs Settings › Live events on.

### Changed
- Power-ups that unlock or modify an emote: the emotes, and the ways to modify one, are now spread in even columns across the whole dialog, without the gap on the right. Modifier names can take two lines.
- Full screen without chat (landscape or a tablet) is remembered: minimising the player and opening the stream again, starting another stream, or reopening the app keeps chat hidden until you show it again with the chat button.

### Fixed
- Stream stats: with large text, the line under a box ("target 3.5 s", "Catching up", the speed it's heading for, the bitrate) was cut off. When those lines can't fit at your text size, every box now keeps room for two lines, so they show in full and the stats area stays the same height as they change.

## [1.8.5] – 2026-12-04

### Changed
- Chat spaces messages as Twitch's website does: repeated spaces show as one, and the invisible characters bots add to get past Twitch's duplicate-message check no longer leave a double gap. Copying a message still gives its text exactly as sent.

## [1.8.4] – 2026-12-04

### Fixed
- Latency no longer reads far too high (e.g. 30 s while the stream plays 1–2 s behind) after a streamer drops packets or reconnects and Twitch's timestamps fall behind real time; the player also stops chasing that phantom latency (endless catch-up, jumps to live, stalls).
- Stream stats: after a streamer's connection drops and comes back, Twitch's own timestamps for the stream can be tens of seconds off, and the latency then read 30 s or more while the stream was really a few seconds behind. The player also sped up to catch up with that and ran its buffer dry. It now measures the latency from the video still arriving live instead.

## [1.8.3] – 2026-12-03

### Changed
- The chat box starts each message with a capital letter (your keyboard's Shift is on for the first letter). Tap Shift off first for a message that starts with a lowercase emote name.
- The video player's volume works like the live player's: the slider is always shown next to the speaker, and both show the level as a percentage. Videos start at the same volume as live streams, and changing it in either one keeps it for both.

### Fixed
- A channel's custom power-ups (bought with Bits) showed under Rewards for 0 points; they're now with the other Bits power-ups, opening Twitch's page to buy them.
- The streamer's @ suggestion in the chat box had no avatar unless they had chatted; it now has one like everyone else's.
- On a channel you moderate, opening someone's channel page from their user card left the card open: a back swipe from that page then flashed the card and didn't go back to the stream. Open channel, Mention and Reply now close the card, as they do on everyone's card.

## [1.8.0] – 2026-12-03

### Added
- **Settings shows the version and build ID** at the bottom of the main Settings page, e.g. `Ultraviolet
  1.8.0-beta.1 (build 3fa9c1e)`, so every build on the phone can be told apart. Revert: revert the "Settings shows
  version and build ID" commit (follow-up PR to #131).

### Changed
- **Less idle work, one copy of the login link rules.**
  - Chat no longer wakes every 120–150 ms when nothing arrives: the chat views and multi-view chat sleep until a
    message comes, then batch as before.
  - A viewer's card stops redrawing on every chat update.
  - Dates and times reuse their formatters instead of building one per list item.
  - Both login web views (device-code and twitch.tv login) share one set of rules for which links stay, are
    blocked or open in the browser.
  - The three stream grids share one layout.
  - `release.js` runs its git/gh checks through shared helpers.
  Revert: revert this branch's merge commit.
- **Code cleanup (no feature changes).** A single shared helper now formats durations and countdowns, and another
  reads Twitch timestamps; both replace several private copies. The duplicated full-screen system-bars code, the
  Home insets and the `changelog.js` version read are each down to one place. Faster paths:
  - stream playlist and playback-token responses are read off the main thread;
  - Settings search no longer recompiles its regexes on each keystroke;
  - chat name colours are remembered per row;
  - the latency regexes are skipped when their tags are absent.
  Video and clip times now always use ASCII digits, as the stream-manager countdowns already did. Revert: revert
  this branch's merge commit.

### Fixed
- **Multi-view "Not sent" lines name the reason** when Twitch gives only a code (they said nothing before); both chat
  views word drop reasons the same way. Revert: revert this branch's merge commit.

### Developer
- **Build scripts checked.** README now describes what `build`/`rebuild` really do before building (GitHub's latest
  `main`; another branch only when it has work GitHub lacks) and lists the `-Refresh` switch; the runner no longer
  reads the redundant `UV_NO_INSTALL` variable (`Publish release` passes `-NoInstall`). Revert: revert this branch's
  merge commit.
- PRs that change `scripts/` now get a *Scripts check* workflow: `scripts/run.ps1` must parse and the node script
  tests must pass. HANDOFF and a `build.gradle.kts` comment point at the current script docs. Revert: delete
  `.github/workflows/scripts-check.yml` (same commit as above).
- **One script runner for every platform.** `scripts/run.ps1` (`build`, `test`, `rebuild`, `send-apk`, `publish`,
  `make-key`, `setup`) replaces `build.ps1`/`build.sh`, `rebuild.*`, `send-apk.*`, `publish-release.*` and
  `make-release-key.*`; each task has a `.cmd` (Windows double-click) and a same-named `.sh` (Linux/macOS, needs
  `pwsh`) in `scripts/`. New: `Test Ultraviolet`; `Rebuild Ultraviolet (all)` now also runs the tests; `Send APK to
  phone` also offers a build when the source changed since the newest APK. Revert: revert this branch's merge commit.

## [1.7.0] – 2026-12-03

### Added
- Channel pages in the app: banner, picture, followers, join date, last live (or live now), Watch live / Open chat, Follow, the go-live bell and Share, with About (bio, links, schedule, panels), Suggestions (live channels Twitch suggests on that page), Videos and Clips tabs. Offline channels open it from the lists, search (tapped, or typed and Enter), the activity list, user cards ("Open channel"), channel links in chat and the streamer's picture on the stream screen; live channels still open straight to the stream. Channel menus have one "Channel page" item for it, in place of the twitch.tv page (mobile and desktop site) items; "Open in browser" stays.
- Video player: past broadcasts, highlights, uploads and clips play in the app, with play/pause, skipping 10 s (buttons or a double tap), a seek bar to scrub, volume, full screen, picture-in-picture, quality and speed (0.25× to 2×). Videos resume where you left off; sub-only videos play with your twitch.tv login if you're subscribed. Opening a video ends the live stream that was playing.
- Chat replay for channel videos: the chat as it was at that point in the video, under the video (beside it in full screen, with a button to hide it), with the channel's badges and 7TV/BTTV/FFZ emotes. It follows seeking and skipping.
- Clip and video links in chat open in the app's player (a video link's `?t=` start time included), and so does tapping a clip's preview card.

### Developer
- **Windows: four double-click scripts.** `Build Ultraviolet.cmd` asks Release or Debug (Enter = Release; a missing
  release key is created after a warning) and offers to send the APK over Wi-Fi when no phone is on USB;
  `Rebuild Ultraviolet (all).cmd` also stops the Kotlin daemon and re-checks dependency downloads; `Send APK to
  phone.cmd` offers to build an APK first; `Publish release.cmd` now builds the release on this PC, suggests the next
  version, checks the GitHub CLI, `main`, the JDK/SDK and the key first, and finishes an unfinished release when run
  again. Removed: the separate debug/release build files, `Run tests.cmd`, `Make new release key.cmd` and the
  GitHub-builds-it `Publish release` (use `node scripts/release.js <version>`). Revert: revert this branch's merge
  commit.

## [1.7.0-beta.10] – 2026-12-02

### Added
- Chat identity: a button left of the chat input (showing your current badge) opens a sheet to pick your global badge, a custom badge for the channel you're in, and your name colour (Twitch's 15 colours, or any colour with Turbo or Prime), with a preview. Needs the twitch.tv login.
- Twitch's own power-ups for points work in the app: Highlight my message, Send a message in sub-only mode, Unlock a random sub emote, Choose an emote to unlock (emote picker) and Modify a single emote (emote and modifier picker). Bits power-ups still open Twitch's page.

## [1.7.0-beta.7] – 2026-12-02

### Added
- /me works in chat and multi-chat (also for mods), and /me messages from others show without the colon. Settings › Chat › "/me messages" picks italic, colored or both.

### Fixed
- Stream stats: the latency no longer reads several seconds (or tens of seconds, after connection trouble) too high, and "jump to live" goes back to live instead of stopping well short or landing too close (which caused stalls right after jumping). The app now measures latency from the live edge when Twitch's timestamps throw the player off.

## [1.7.0-beta.4] – 2026-12-02

### Fixed
- Chat: no more "connection refused" fallback caused by leftover Twitch chat subscriptions from days ago. The app clears them when it connects and no longer leaves new ones behind when a connection drops mid-setup.

## [1.7.0-beta.3] – 2026-12-01

### Added
- User cards show when the person was last live ("Last live 28 Nov 2026 (3 days ago)"), or "Live now", under the follow info. Nothing shows for people who have never streamed.

### Fixed
- Tapping a chat badge opens its info reliably; a tap on a badge's right half used to open the user card instead.
- Chat: after switching between Wi-Fi and mobile data, the app frees its old Twitch chat connection right away, so the next chat isn't refused for "too many connections" (which made it fall back to the plain chat connection).
- Chat links with an "@" in them (youtube.com/@name, tiktok.com/@name) are tappable all the way, instead of stopping at the "@".

## [1.7.0-beta.1] – 2026-12-01

### Changed
- The app says "device" instead of "phone" (e.g. "Saved on device", "Keep chat on this device"), since it runs on tablets too.

### Fixed
- Chat no longer drops and reloads every few seconds when Twitch refuses the app's chat connection (seen with the same account watching on another device at the same time): the chat is read the way it is when signed out instead, and sending works as usual.
- A viewer's card in a channel you don't moderate says follow info is only visible to the channel's mods, instead of "Not following" (Twitch no longer shares follows with other viewers).

## [0.2.0-beta.46] – 2026-11-30

### Added
- **Adaptive latency target:** with Low latency the player now starts 1.5 s behind the broadcaster and only comes
  down to 1 s after a couple of minutes without trouble. A stall, video that arrives later than the target leaves
  room for, a connection slower than the quality, or a buffer that runs almost dry moves the target further out
  (up to 5 s; Normal latency 6-10 s) and gives the player real buffer at the new target, so it doesn't stall again
  right away; it comes back closer slowly, and more slowly still if a lower target failed before.
- Streams that can't do low latency get a matching target by themselves: channels without Twitch's low latency,
  ad breaks (no prefetch around ads), streams through a proxy and multi-view tiles.
- Settings › Player: **Adapt to connection** (on by default) and **Lowest latency** (Auto, 1 s, 2 s, 3 s).
- The info boxes show the current target with an arrow when it was raised, and a line saying why and when
  ("Target 2.5 s · raised after a stall, 40 s ago"). Every change of the target is in the debug log (`playback`).
- Rewards list: a "Redeem without asking" switch that redeems rewards up to a points limit with one tap (default 500, change it with the pencil). It's off again each time the list opens.
- Rewards list: Twitch's power-ups have their own tab (points power-ups such as Highlight my message, plus Bits power-ups), used on Twitch's page; your Bits balance shows next to your points.
- Your current watch streak shows under the chat as Twitch has it (twitch.tv login), not only after you shared it in chat.
- Multi-view: a reset button clears every stream and the layout with one tap, with Undo for a few seconds.
- **First version of the app.** Log in with Twitch (approve a code on twitch.tv), see which channels you follow
  are live, browse the top streams, or open any channel by name.
- **Watch streams** in a native player: choose the quality or audio only, picture-in-picture, keep listening in
  the background with lock-screen controls, landscape view with chat beside the video.
- **Live chat** with badges, Twitch emotes (animated too), your mentions highlighted, replies, deleted messages
  greyed out, and sub/raid/announcement notices. Send messages, and reply by long-pressing a message.
- **Ad blocking** (Settings › Block ads, off by default): Twitch's stitched-in ads are taken out of the stream.
  During an ad break the app keeps playing an ad-free backup copy of the stream when Twitch offers one (Settings ›
  Keep playing during ads); otherwise the player pauses with a countdown. Pre-rolls end sooner, and playback that
  freezes around ad breaks is unstuck automatically.
- **Ad-free with your Twitch account** (Settings): log in to twitch.tv in the app (or paste a token) so Turbo
  and channel subscriptions remove ads in the player.
- **Third-party proxy** (Settings, off by default): fetch streams through a proxy server of your choice, after a
  warning about what that means for privacy and safety. Falls back to Twitch directly if the proxy fails.
- **Support mode:** tap the heart on a channel's player to let that channel's ads play even with ad blocking on.
  Manage the list in Settings.
- **Settings** screen (menu › Settings).
- **Go-live notifications** (Settings): checked about every 15 minutes.
- twitch.tv links can open in the app (allow it in App info › Open by default).
- Cheers in chat show as Twitch shows them: the animated cheer image for the tier (Cheer, Uni and the channel's own cheers), then the amount in the tier's colour, instead of bold "Cheer100" text.
- Settings › Playback › "Experimental stream token": asks for streams as Twitch's website player, from usher's v2 playlist, and asks again without the login when Twitch refuses the token for it (as Xtra does). Off by default. Under it: "Ask for AV1 too" and "Ask for the token through a proxy" (an HTTP proxy, optional login; the video and your twitch.tv login never go through it).
- The debug report and build output show a build ID next to the version (e.g. `0.2.0-beta.14 (build 3fa9c1e)`), so a build on the phone can be matched to its commit.
- **7TV paints and badges in chat:** chatters' 7TV badges appear after their Twitch badges (tap one for its name), and 7TV name paints color their usernames with the paint's gradient, picture, and glow. Both also appear in the user card. Settings › Chat has a new "7TV name paints" switch and a "7TV" badge group. Image paints show their first frame. Names fill in as people chat, because 7TV only announces users whose 7TV extension is active.
- **BTTV personal emotes:** emotes that BTTV Pro users added for themselves now show in their own messages, like 7TV personal emotes.
- **Official subscription check:** whether you're subscribed to a channel (for ad-free viewing) is now asked from Twitch's official API first, with the website check as the fallback and for Turbo. The player's "Ad-free: subscribed" note now shows your tier.
- **User card for everyone:** tap any name in chat for their picture, account age, how long they've followed the
  channel (when Twitch's website says), and every message of theirs the app has seen in this channel. From there:
  mention, reply to their last message, copy the name, open their channel, block or unblock, or report on
  twitch.tv. Moderators get the same actions on their card. Twitch has no API for anyone's full chat history, so
  the list is what your phone kept and what recent-messages had.
- **Shared Chat:** a banner shows which channels share the chat, and each message from another channel is marked
  with that channel's picture (or name, or not at all, in Settings › Chat), with the badges it has over there.
  Deletions and timeouts in the other channels apply too. Works without a login as well.
- **Event cards:** subs, resubs, gifted subs (a community gift lists who got them), raids (with the viewer count),
  coloured announcements, Bits badges, charity donations and watch streak milestones show as cards in chat that
  you can dismiss.
- **Redemptions:** channel point rewards that come with a message are highlighted with the reward's name (with the
  twitch.tv login), and the same reward redeemed again by the same viewer stacks into one row with ×N. On your own
  channel every redemption shows, stacked the same way.
- **Polls and predictions** on your own channel show above chat while they run, each dismissible.
- **Channel points:** your balance above chat, and, if you turn it on in Settings › Chat (off by default), the bonus
  chest is claimed for you while you watch. Needs the twitch.tv login; Twitch may refuse to let apps claim.
- **Watch streaks:** your streak in a channel shows once Twitch mentions it in chat. Tap the bell above a channel's
  chat to get a reminder when it's live and you haven't watched this stream yet, optionally with a Lurk button
  (muted, lowest quality; still uses data and battery while it plays).
- **Tap a badge** to see what it is, and hide that badge or whole groups of badges (roles, subscriber, Bits,
  predictions, Twitch, others) in Settings › Chat, where badges can also be made bigger or smaller.
- **Deleted messages** can be greyed out (as before), struck through, blurred or hidden; tap one to see it, tap again
  to hide it.
- **Message times:** none (default), hours and minutes, with seconds, or with the date, in your phone's 12/24-hour
  format; long-press a message for its full date and time, Mention and Copy name.
- **Chat in multi-view:** the chat button opens the chats of all streams together, each message marked with its
  channel's colour (the same as its stream's frame), or one channel at a time. Hide channels you don't want to
  read, and write to any of them (the one you're hearing by default).
- Links in chat are tappable: a twitch.tv channel opens in the app; other Twitch pages (clips, videos) open in the browser; other websites open in the browser or the app that handles them.
- **Emote picker groups:** Favorites, Recently used, Most used, this channel (its Twitch emotes, then its 7TV, BTTV
  and FFZ ones), your emotes from other channels grouped by channel (with the channel's name and picture), Twitch
  extras and global, and the global 7TV/BTTV/FFZ emotes. A row of chips on top jumps between the groups; search
  still covers everything. Hold an emote to add it to Favorites or see its details.
- **Emote details:** tap an emote in chat for a sheet with the large (animated) image, the service, what kind it is
  (e.g. sub emote tier 2, Bits reward, follower, global), the channel it belongs to or who made it, whether you can
  use it in this chat, and buttons to favorite it, copy its name or open its page. Long-press on a message still
  opens the message menu.
- **Emotes of followed channels ahead of time:** in the background, the app downloads the emotes of followed and
  saved channels that were live in the last 7 days, a few channels at a time, and checks them for changes about
  once a day, downloading only what's new. It never runs while you're using the app or a stream plays.
  Settings › Pre-load emotes of followed channels.
- **Background downloads on Wi-Fi only** (Settings, on by default): background downloads wait for Wi-Fi.
- **GIF link previews** (Settings, off by default): a small preview under messages with links to GIFs (Giphy, Tenor
  or any `.gif`); tap it to open the link.
- Settings › Chat: "Keep keyboard open after sending a message" (on by default). Turn it off to have the keyboard close once a message is sent (channel chat and multi-view chat).
- **Polls, predictions, hype trains and pinned messages for everyone:** in any channel, they now show as banners
  over the chat, the way twitch.tv shows them: a running poll or prediction (also one that started before you
  opened the channel), its result for a while after it ends (✓ on the winner, "points refunded" when canceled), the
  hype train's level, progress and time left, and the message a moderator pinned. Each can be dismissed.
- **Channel point redemptions for viewers:** rewards redeemed without a message now appear in chat too, stacking
  (×N) when the same viewer redeems the same reward again, also in the multi-view chat. Messages sent with a reward
  show the reward's name even without the twitch.tv login.
- **7TV live:** emotes a channel adds, removes or renames on 7TV work in chat (and the picker) at once, without
  reopening the channel; switching the channel's active set too.
- **7TV personal emotes:** 7TV subscribers' personal emotes show in their own messages.
- **Settings › Live events:** turns the polls/predictions/hype train/pin banners and redemption rows off. They use
  the connection Twitch's website uses, which isn't an official API.
- **Raid banner:** when the channel you're watching raids another, a banner over the chat says "Raiding X in 0:42"
  with how many viewers are going along, then "Raided X", with **Go now**. **Settings › Live events › Follow raids
  automatically** (off by default) opens the raided channel by itself when the raid goes (the stream goes to the mini
  player or stops, as when you open any channel; not in the multi-view).
- **Live viewer count:** the viewer count in the stream info and next to LIVE on the player updates about every
  30 seconds as Twitch counts, instead of once a minute.
- **Stream ended:** when a stream ends while you watch, the player plays out what it has and then stops (instead of
  retrying for a while), and a banner offers the channel page or to stay in chat. When a channel you have open
  (offline, or after it ended) goes live, a banner offers **Play**.
- **Clip previews in chat:** messages with a Twitch clip link get a small card with thumbnail, title, length, channel,
  who clipped it and views; tap opens the clip. **Settings › Chat › Clip previews** (on by default; nothing is looked
  up when off).
- **"Bonus ready"** in the channel points row exactly while a bonus chest is waiting (with the twitch.tv login): the
  automatic claim, if on, now claims it the moment Twitch offers it, and tapping the chip opens **Claim on Twitch's
  page**. The balance updates as points come in.
- **Gifted subs on the user card:** "Gifted N subs here" when chat showed that person's gift total.
- Chat box: typing @ suggests names of people seen chatting in the channel (since you opened it, plus the earlier messages loaded above the chat), latest first; tap one to complete the mention.
- **Moderation toolkit** in channels you moderate (or your own). It only shows where Twitch says you are the
  broadcaster or a moderator.
- **User card:** tap a name in chat to see the account's age, how long they've followed, what they said in this
  channel recently (kept on your phone for 14 days), and your own private notes about them. From there: timeout for
  1 min / 10 min / 1 h / 24 h or a custom time, ban with a reason, unban, warn, delete the message.
- **Swipe a chat message** right to delete it, or left for a 10-minute timeout. Timeouts and bans come with
  **Undo** in the message at the bottom; bans always ask first.
- **Long-press a message** for Reply and Copy (everyone), plus Delete, Timeout, Ban and the user card for
  moderators.
- **Ban a bot wave:** long-press a spam message › "Ban everyone who sent this…" lists every account that sent the
  same text in the last minute (even with invisible characters or counters added), all ticked. Untick anyone to
  spare, confirm, and the app bans them one by one, pausing when Twitch asks it to slow down.
- **Mod bar** above the chat box: slow mode, followers-only (with durations), subscribers-only, emote-only, unique
  chat and shield mode, always showing the channel's current state, plus the AutoMod queue.
- **Raid and bot detector:** messages per second against the channel's usual pace, with the share of first-time
  chatters, brand-new accounts and copy-pasted text. A sudden suspicious burst or an incoming raid shows a warning
  with a one-tap **Lock down** (followers-only for 10 minutes plus emote-only), which you can lift again in one tap.
- **Moderator chat commands:** `/ban`, `/timeout`, `/unban` (`/untimeout`), `/warn`, `/slow`, `/slowoff`,
  `/followers`, `/followersoff`, `/subscribers`, `/subscribersoff`, `/emoteonly`, `/emoteonlyoff`, `/uniquechat`,
  `/uniquechatoff`, `/shield`, `/shieldoff`, `/clear`, `/announce` (and `/announceblue` etc.), with the same defaults
  as twitch.tv. Start a message with `//` to send text that begins with a slash.
- **Moderation screen** (menu › Moderation): the channels you moderate, live ones first. Each has tabs for the
  AutoMod queue (allow or deny), unban requests (approve or deny with a note), the mod log and messages from
  suspicious users (possible ban evaders, restricted users).
- **Lurk button on the player** (next to picture-in-picture): the same incognito icon as the media notification's,
  struck through when not lurking.
- **Data saver** (Settings › Data saver): on mobile data or any metered connection, either limit the video to a
  bitrate you pick (250 kbit/s to 5 Mbit/s, shared between multi-view streams), stop streams (chat and the rest keep
  working), or cut the app's connection completely. Stopped streams say so on the player with **Play anyway**
  (until the next Wi-Fi) and start again by themselves on Wi-Fi unless turned off.
- **Font, text size and screen size** (Settings › Appearance): System, Sans serif, Serif, Monospace or Handwriting;
  text 80-200% and screen (everything) 70-150% of the phone's own sizes.
- **Picture-in-picture & background** (Settings): what back does on the player (mini player, picture-in-picture,
  leave the app without a window, close the player); picture-in-picture on leaving the app, separately from the
  player and from the mini player; picture-in-picture while lurking; lurk with sound in the PiP window; what the
  stream does on leaving the app without a window, when the screen turns off and when the PiP window is closed (keep
  playing, lurk muted, lurk with sound, pause, or stop so nothing loads; paused and stopped streams play again at
  live once you're back); and whether lurk the app switched on by itself ends when you're back.
- **Integrity token (Experimental)** (Settings › Experimental, with the twitch.tv login; off unless turned on): copies the integrity token
  Twitch's own page makes while a signed-in Twitch page is open and sends it with the app's follow, unfollow, bonus
  claim and redeem, to see whether Twitch then accepts them in the app.
- **Automatic integrity token for the stream token** (Settings › Experimental; on by default): when Twitch refuses the stream token until its integrity check is passed, the app
  loads the channel's twitch.tv page out of sight, copies the integrity token Twitch's page makes and asks again with
  it, keeping your twitch.tv login where it can. Needs a phone whose WebView supports profiles.
- **Report minutes watched** (Settings › Playback, on by default, needs the twitch.tv login): while a stream
  plays in the app, Twitch is told once a minute that your account watches it, as its website player does, to test
  whether watch streaks count without Twitch presence.
- **Lurk and Close in the media notification** (and the lock screen's media controls): Lurk mutes the stream (and
  folds the video if set so), Stop lurking brings the sound back, Close stops the stream.
- **Notification picture** (Settings › Player): a frame of the video (Twitch's preview, renewed every 5 minutes, the
  default), the channel's picture, the category's box art, or none.
- **Settings search** at the top of Settings: type any part of a setting's name or description to jump to its page.
- **Scripts** (Settings › Scripts): uBlock Origin style rules such as `twitch.tv##+js(no-fetch-if, edge.ads.twitch.tv)`
  for Twitch's pages inside the app (presence, channel page, bonus page). Built in: no-fetch-if, no-xhr-if,
  set-constant, abort-on-property-read; add resource lists by URL (e.g. vaft-ublock-origin.js) for the rest.
- **Date and time format** (Settings › Appearance): 12 or 24 hours and the date order, instead of the phone's.
- **Back opens picture-in-picture** (Settings › Player): turn it off to just leave the app with back.
- **Recently used emotes**: choose how many the picker shows (30 by default).
- **Suggest without @ or :** (Settings › Chat, on by default): people who chatted are suggested for any word, like
  emotes; people suggestions have their avatar (can be turned off) and a coloured frame.
- Landscape: the stream stats above the chat fold away with a swipe up (and come back with a swipe down), as in portrait.
- Shared Chat marks every message with its channel's avatar, this channel's too (an initial until the avatar loads).
- Claiming the bonus chest presses Twitch's own button on its page in the background, without opening it; the page
  only opens when that doesn't work.
- **Mute** a followed streamer (⋮ on a stream card or the channel screen): they disappear from every feed (Following,
  Browse, categories, tag results) and every notification (go-live, watch streak reminders) but stay followed on
  Twitch. Settings › Start screen › Muted streamers lists them to unmute.
- **Browse quick filters**: tag chips under the search box (English, FirstPlaythrough, Speedrun, Blind, Chill,
  Competitive) show live streams with that tag in one tap; "Edit" adds your own tags, removes any, or brings the
  defaults back.
- The stream stats say where stutter most likely comes from: your connection, Twitch, the broadcaster's stream or
  this phone, with the number behind it.
- A note under the chat when the streamer has watch streaks turned off; turning on the streak reminder there says
  so instead.
- Chat labels messages sent with a power-up ("Highlighted their message · 150 points", "Gigantified an emote ·
  50 Bits") and shows the cost on redemptions ("Redeemed Hydrate · 500 points").
- Pinch the stream lists (Following, Browse, a category) or the emote picker to show more or fewer columns and rows: spread two fingers for bigger cards, pinch for smaller ones. The size is remembered; the stream lists share one size.
- Redeem channel point rewards: tap the points balance under the chat to see the channel's rewards (cost, prompt, paused / sold out / cooldown / points missing) and redeem one, with a text when it asks for one; if Twitch wants its integrity check, Redeem on Twitch's page opens the signed-in popout chat.
- The viewer pinned message banner shows two lines and expands on a tap.
- Gesture settings (Settings › Player): the tap window (how long a tap waits for a second or third one), the long press time, how far apart the taps may land, a short vibration when a gesture runs, and swipes on the video on or off.
- "Claim on Twitch's page for me" (Settings › Chat, with auto-claim on), an accessibility option: when Twitch refuses the app's bonus claim for its integrity check, the app opens Twitch's own chat out of sight, signed in (own web profile, wiped right after), and presses the bonus button; the chat page opened from the bonus chip presses it too.
- A quiet line at the top of Settings: "Requests or issues? Visit the community and developer on Twitch or Discord!"

- **Pause when other apps play sound** (Settings › Player, on by default): turn it off and the stream keeps playing alongside music, videos or other apps (and no longer pauses them). Calls still pause it on Android 12 and newer, and it plays on after the call.
- **First-time and returning chatters** stand out in chat as on twitch.tv: first-time chats (and intros) get a purple background and a "First-time chat" label, returning chatters a "Returning chatter" label. With a login the flags are read from Twitch's IRC beside EventSub, which lacks them. Power-up messages and cheers are highlighted too.
- **Log in inside the app:** "Log in with Twitch" now opens twitch.tv's own pages in the app with the code already
  filled in: sign in if asked, tap Authorize, done. No code to type, no switching to the browser. "Use browser
  instead" is still there as a fallback. Google and Apple sign-in don't work inside apps (Google and Apple block it);
  use your Twitch username and password there, or the browser.
- **Optional: keep the twitch.tv login while logging in** (a checkbox, off unless you tick it) for ad-free streams
  with subs/Turbo and for following from the app. It is stored encrypted and only sent to gql.twitch.tv; the login
  page's cookies are wiped afterwards either way.
- **New start screen:** Following, Browse and, if you moderate an active channel, Moderation as pages you can swipe
  between, with a floating tab bar (bottom, or top in Settings › Start screen) that hides while you scroll down.
  - **Following** lists the channels you follow on Twitch and the ones saved on the phone together: live ones first,
    then the offline ones.
  - **Browse:** search for channels and categories, top categories (tap one for its live streams), top live streams,
    and "Recommended": live channels in the categories your follows are streaming in right now (Twitch's API has no
    recommendations of its own).
  - **Moderation** appears when you moderate a channel that streamed in the past 14 days, or streamed yourself in
    that time (checked once a day). The Moderation screen stays in the menu as well.
- **Stream tags** on stream cards (three and "+N") and all of them under the title on the channel screen. Tapping a
  tag on a card filters the loaded lists by it (Twitch's API can't search streams by tag).
- **Channel pages in the app:** twitch.tv's page of a channel (about, schedule, videos, clips) as the mobile or the
  desktop site, from the ⋮ on the channel screen and on stream cards. Not logged in, nothing kept, video in the page
  blocked to save data; links to other sites open in the browser.
- **Follow and unfollow** from the channel screen and the stream card menus, with the follow state shown. Twitch's
  official API can't do this, so it goes through twitch.tv with your twitch.tv login. Right now Twitch refuses
  follows from anything but its own website and apps (it asks for an integrity check); the app then says so and
  offers to open the channel on twitch.tv or save it on the phone instead.
- **Go-live notification timing:** check every 15, 30, 60 or 120 minutes, quiet hours (no notifications, or no checks
  at all), and a bell on each channel to mute its notifications.
- **Settings › Debug:** recent app events and errors, device, settings and playback stats in a report you can share
  or copy when reporting a problem. Tokens, addresses, e-mails and account names are left out.
- **Quality for Wi-Fi and mobile data:** Settings › Player has a default quality for each (Auto, Source, 1080p,
  720p, 480p, 360p, 160p or audio only; 480p on mobile data by default). It applies when a stream starts and when
  the phone changes network, without reloading the stream (except to or from audio only). Multi-view keeps to the
  mobile-data limit too. A quality picked in the player still wins.
- **Video size:** Fit (the whole picture, the default), Fill (zoomed to fill, edges cut off) or Stretch, in
  Settings › Player and remembered. In fullscreen, pinch to zoom and drag to look around.
- **Gestures on the video,** set in Settings › Player: tap shows the controls, double tap shows or hides chat
  (fullscreen in portrait), triple tap makes a clip, long press does nothing until you pick something. Also
  available: fullscreen, play/pause, mute, fit/fill, jump to live, picture-in-picture. A single tap only waits for
  a second one when a double tap has something to do.
- **Clips from the player:** a clip of the last 30 seconds, with its link to copy, share or edit on Twitch. Needs
  the Twitch login; logins from before clips were possible are asked to log in again.
- **Camera cutout:** in landscape the video stays clear of the notch or camera hole by default; Settings › Player
  can let it use the whole screen. The player's buttons always stay clear of it.
- **Ad-free with your subscription:** with the twitch.tv login in Settings, a channel you're subscribed to (or any
  channel with Turbo) plays straight from Twitch, ad-free, without the proxy and without ad blocking, and the
  player says "Ad-free: subscribed".
- **Continue without login:** use the app without a Twitch account. Watch streams, read chat (read-only), browse
  the top streams and keep a list of channels on your phone. Chatting, Twitch follows, moderation and the stream
  manager still need a login; "Log in" in the menu goes back to the login screen.
- **Saved channels:** a bookmark on every channel saves it on the phone (with or without a login). The new
  **Saved** tab lists them, live ones first; add several at once by name or twitch.tv link. Go-live notifications
  include saved channels too.
- **Mini player:** leaving a stream keeps it playing in a small window over the rest of the app. Drag it anywhere,
  tap it to go back to the channel (chat included), or close it. Can be turned off in Settings › Playback.
- **Info boxes** under the video (above chat in landscape): latency to the broadcaster, how far behind the target,
  the catch-up speed, the buffer and the quality. Tap them for connection speed, dropped frames, stalls, data used
  and the phone-clock correction. A "Jump to live" button appears when playback is far behind.
- **Catching up without reloading:** when playback falls behind, it plays slightly faster (1.05×–1.25×, set in
  Settings › Playback) until it's back, and slightly slower when the buffer is nearly empty, so short network dips
  don't stall it. After repeated stalls it settles a little further from live for a while.
- **Low latency** (on by default): Twitch's low-latency mode, with the player tuned for it. It aims for 1 s behind
  the broadcaster, moves out a quarter second per stall but never past 2 s, and comes back down when the
  connection is steady. A stream starts right at that point instead of up to a segment further back. Channels
  with low latency turned off by the broadcaster play at about 3.5 s, and the info boxes say so. Toggle it in the player menu or in Settings.
- **Refresh** button on the player: reloads the stream in place and goes back to live.
- **Lurk mode** (player menu): mutes the stream, plays the lowest video quality and folds the video away so chat
  gets the room (the folding can be turned off). In the mini player it's a small pill.
- **Multi-view:** watch up to four streams at once (Menu › Multi-view, hold a stream card › Add to multi-view, or
  the player menu). Layouts: grid, one large with the others beside or under it, or stacked. Tap a stream to hear
  it, hold it to make it the large one, move it, open its channel with chat, or remove it. Your picks and layout
  are kept.
- **Swipe down to minimize:** pull the video down (or tap the chevron) to leave the channel with the stream going
  on in the mini player.
- **Volume slider** in the player next to the mute button; the level is remembered.
- **Chat history:** a channel opens with its recent chat: the messages you saw there last time (kept on the phone,
  up to 1,000 per channel for 7 days) and the ones from before you joined, from recent-messages.robotty.de (the
  chat logger Chatterino uses). Earlier messages are slightly dimmed, with deletions and timeouts applied. Both can
  be turned off in Settings › Chat history, which also deletes what's kept.
- **Pinned messages (moderators):** long-press a message › Pin to chat for 1, 5, 10 or 30 minutes or until the
  stream ends. The pinned message shows at the top of chat with the time left, Unpin and Keep pinned longer.
- **Warn** in the message long-press menu (it was only on the user card).
- **Emotes and badges load ahead:** a channel's 7TV, BTTV, FFZ and Twitch emotes and its chat badges are downloaded
  as soon as the channel opens, so they appear at once instead of popping in (at most 250 on mobile data).
- Share your watch streak in chat from the app, with an optional message: a "Share streak" button appears under the points when Twitch offers it.
- Hold "Watch N together" to clear the multi-view's channels at once (with Undo), instead of removing each one in the multi-view.
- **Stream manager** (menu › Stream manager) for running your own channel from your phone while you stream from
  your PC:
  - **Overview:** live or offline, viewers, uptime, when the next ad runs and how many snoozes are left; snooze
    the next ad, run an ad break (asks first), add a stream marker, create a clip (with a link to edit it).
  - **Stream info:** change the title, category (with search), tags and language, and save combinations as
    presets you can fill in with one tap.
  - **Polls and predictions:** start them, follow the votes live, end a poll, close a prediction, pay out the
    winning outcome or cancel and refund (each asks first).
  - **Rewards:** a live queue of channel point redemptions to mark done or refund, and creating, editing,
    pausing and deleting rewards. Twitch only lets an app handle redemptions of rewards made in that app; rewards
    made on twitch.tv are shown with a note and can be copied into the app.
  - **Raid:** pick a live channel you follow or search one, start the raid (asks first) and cancel it during
    Twitch's countdown.
  - **Activity:** follows, subs, resubs, gift subs, cheers, incoming raids, redemptions, polls, predictions, ad
    breaks and going live/offline, as they happen.
- **OBS remote** (Stream manager › OBS) for OBS 28 or newer over its built-in WebSocket server: switch scenes,
  start and stop streaming and recording (stopping asks first), mute and unmute audio sources, and watch stream
  health (bitrate, dropped/skipped/missed frames, FPS, CPU) every 2 seconds. Reconnects by itself when the
  connection drops. The password is stored encrypted on the phone and never sent over the network. Optionally
  asks before switching scenes while live.
- **7TV, BetterTTV and FrankerFaceZ emotes in chat:** the channel's and the global ones show as images, animated
  ones move, wide ones stay wide, and overlay (zero-width) emotes like 7TV's RainTime are drawn on top of the emote
  before them. When two services have an emote with the same name, the channel's wins over the global one, and 7TV
  over BTTV over FFZ (like Chatterino).
- **Emote picker:** the smiley button in the message box opens your Twitch emotes, the channel's 7TV/BTTV/FFZ emotes
  and the global ones, with a search. Tap one to add it to your message.
- **Emote suggestions while typing:** type two letters of an emote name (or `:` and one letter) and matching emotes
  show up above the message box; tap one to complete the word.
- Settings › Third-party emotes: turn 7TV, BetterTTV or FrankerFaceZ off (all on by default).
- **Twitch presence while watching** (Settings, off by default): while a stream plays in the app's player, Twitch's
  own channel page runs next to it in a small tile, signed in with your twitch.tv web login, muted and at its lowest
  quality, so Twitch's website sees you watching. Tap the tile for the whole page (Follow or the points bonus with
  Twitch's own buttons), the running time, estimated data and Stop. For all channels or picked ones, always or only
  while lurking, Wi-Fi only or also mobile data, stopping after 15/30/60/120 minutes or never. About 90–225 MB extra
  per hour. Whether Twitch counts it for watch streaks and channel points isn't documented; check on your account.
- The debug report has a "Twitch presence" section (settings and state, no names).
- **Fold the stream info away:** on the channel screen, swipe up on the title/tags area (or on the video) and the
  chat gets the room; a one-line strip with the title stays, so you can pull it (or tap it) back down. It follows
  your finger and remembers how you left it while the app runs.
- **Stream info in landscape:** title, category, viewers, uptime and tags now lie over the top of the video. Swipe
  down on the video to show them, up to hide them. Swiping down while they're shown still sends the stream to the
  mini player, as before.
- **Search by tag:** tap a tag on any stream (cards, a category, the channel screen) to see the live streams with
  that tag, most watched first, on the Browse page. ✕ or back leaves the tag search.
- **Your channel in one tap:** tap your account picture at the top of the start screen. Holding it opens the menu.
- When Twitch refuses a stream with its integrity check, the player says so and offers "Watch on twitch.tv" next to Try again.

- Chat stays connected for 5 minutes after you leave the app (a quiet notification shows meanwhile, with Disconnect). Settings › Chat › "Keep chat connected in the background": 5, 10, 15, 30 or 60 minutes, or always.
- Multi-view chat also stays connected in the background for that long, instead of disconnecting at once.
- Chat keeps running while the stream plays on in the mini player or its picture-in-picture window, so everything since is there, nothing missed, when you open the channel again (it used to rejoin from scratch).

- Stream cards show the channel's avatar on the preview, bottom left by default (Settings › Start screen: any corner, or off).
- Each start-screen page has its own categories in a bar on top: Following has Live, Activity (upcoming scheduled streams of your follows) and Offline (most recently live first, with when they were last live); Browse has Top Categories, Recommendations and Networking (people you reply to a lot in chat, and channels that raided you or that you raided, learned on the phone from now on).
- Settings › Start screen › "Mod tab for any channel I moderate".

- Themes: Settings › Appearance picks light, dark or the system's, a black background in dark mode (on by default, as before), and the colour: wallpaper colours (Android 12+), Ultraviolet purple, or Slimstream's themes: Change with the seasons (with your hemisphere), Winter, Spring, Summer, Autumn, Forest, Ocean, Lavender, Berry, Midnight, Red, Orange, Yellow, Green, Blue, Purple, Pink, Camino, Gray and E-ink.
- Watch streaks: when Twitch pays your streak bonus (with the twitch.tv login, while a stream plays), a card in that chat says you kept it, and the row under the chat shows "Watch streak kept" (with the length, once you've shared it in chat). Settings › Chat › "Notify me when I keep a watch streak" adds a notification (quiet hours apply).
- **Follow on Twitch's page:** when Twitch refuses the app's follow or unfollow (it asks for an integrity check only
  its own apps pass), the dialog offers the channel's twitch.tv page inside the app, signed in with your twitch.tv
  login for that page only. Tap Twitch's own Follow button there; when you come back, the app checks with Twitch and
  updates its button (and the channel's follower emotes). Everything the page stored is wiped when you leave.
- **Claim on Twitch's page:** when the automatic channel points claim is refused, a button under the chat opens the
  channel's chat on twitch.tv the same way, to claim the bonus with Twitch's own button.
- **Auto-lurk for watch streaks** (Settings › Chat, off): after you allow it to run in the background (Android's
  battery optimisation exemption, explained first), the app can play a picked channel that went live and you
  haven't watched by itself, muted in the lowest quality, for 15 to 60 minutes, with a notification to stop it. Not
  during quiet hours, on low battery or battery saver, on mobile data when background downloads are Wi-Fi only, or
  while you use the app. Twitch doesn't say whether viewing in another app counts towards a streak.
- **Emote info for any Twitch emote:** the info sheet now shows the owner, kind and tier of Twitch emotes that aren't
  yours, the channel's or global ones (e.g. another channel's sub emote), and of every Twitch emote when not logged
  in.
- `Rebuild Ultraviolet (all).cmd` and `scripts/rebuild.sh`: full rebuild from scratch (deletes all build outputs, then builds debug and release APKs).

### Changed
- After a stall the player waits for more buffer than at the start before playing on, doesn't speed up again for
  a few seconds, and slows down slightly when the buffer keeps falling, before it runs dry.
- Jump to live, the recovery after ad breaks and stalls, resuming after a pause and the switch to an ad-free copy
  never go closer to live than the current target (they used to land at the target the stream started with).
- Refreshing the stream (a fresh link) and turning audio only or lurk mode on or off no longer rebuffer or flash
  black: a second player loads the stream in the background and takes over in step, as for ad breaks (the old
  reload when that can't be done).
- A reload of the same channel keeps what the player learned about the connection, the stall count and the data
  counter.
- Offline channels: rewards without a cooldown or a limit per stream can be redeemed; the ones with them are marked "Probably only while live", and once Twitch refuses one with "not live" it waits for the stream.
- Multi-view: while you type in the chat, the top bar goes and the streams shrink so the chat and its text box stay above the keyboard.
- Home: the app bar is gone; search, your channel and the menu sit in a small floating pill at the top that slides away while you scroll, like the tab bar. With the tab bar at the top, both share one row. Refresh moved into the menu (pulling a list down still refreshes it).
- Settings is split into pages: Playback, Player controls, Chat, Notifications and live events, Supporting streamers, and Appearance and start screen. The twitch.tv login card and the debug screen stay on the main list.
- When Twitch can't be reached, login and the stream lists explain why (no network for the app, DNS blocking
  Twitch, Private DNS) and what to do, instead of "Unable to resolve host".
- Streams are asked for in H.265 as well as H.264, so channels with Twitch's Enhanced Broadcasting can play in H.265.
- The player menu tells apart a quality offered in both H.264 and H.265 ("1080p60 · H.265"), and ad blocking only swaps in a backup copy in the codec already playing.
- The build scripts (`Build Ultraviolet (debug|release).cmd`, `scripts/build.sh`) first get the latest commit of the current branch from GitHub, then build it. Offline, with local commits or with uncommitted changes in the way they warn and build the local copy; nothing is stashed or reset.
- **New permission (log in again):** the app now asks for `user:read:subscriptions`. Existing logins see the "log in again" banner on the start screen, which says what the permission is for. Until then, everything works as before.
- **Chat reconnects better:** a note above chat says when it's reconnecting and when it's back, it reconnects as soon
  as the phone's network returns (or moves between Wi-Fi and mobile data), and the messages missed meanwhile are
  filled in from recent-messages.robotty.de.
- Without a login, every chat the app reads (channel and multi-view) shares one connection to Twitch.
- The phone keeps up to 3,000 messages per channel (was 1,000) for the user card.
- The send button lights up when there is a message to send.
- All your Twitch emotes are in the picker and suggestions: every page and every kind (Bits rewards, Hype Train,
  limited-time, reward emotes and so on), and the channel's follower emotes once you follow it.
- The picker and suggestions only offer emotes you can actually use in the channel: no other channels' follower
  emotes or 7TV/BTTV/FFZ emotes.
- Suggestions while typing put the emotes you use most first.
- A channel opened again shows its 7TV/BTTV/FFZ emotes at once (their lists are kept on the phone); the emotes its
  chat uses most load first.
- **Automatic integrity token for everything Twitch guards:** "Grab integrity tokens automatically" (Settings ›
  Experimental, on by default) is no longer only for the Experimental stream token and has its own row there. When Twitch asks for its integrity
  check, Ultraviolet grabs a token from a twitch.tv page loaded out of sight and tries once more, for the stream token
  in either token style and for follow, unfollow, bonus chest claims and channel point redeems.
- **Seamless switch around ad breaks:** when an ad break can't be filled in place and the stream switches to an
  ad-free copy (and back afterwards), a second player now loads that copy in the background and takes over at the
  same moment of the stream: no rebuffer, no frozen picture. If it can't get ready in time (or on low-memory
  phones) the switch happens the old way, holding the last frame.
- **Ad blocking:** the ad-free copy that fills an ad break now follows the stream's quality when that changes
  during the break; if the copy playing in place of the stream gets ads itself, another ad-free copy is looked for
  and switched to.
- Landscape player: the shading behind the top buttons and the stream info is one smooth gradient, with no darker band starting under the buttons.
- Landscape player: the stream info fades in and out with the controls instead of sliding.
- Landscape: the stream info (avatar, title, game, viewers, uptime, tags) now shows and hides with the player controls instead of staying on screen.
- **Dismissed banners stay dismissed** for two days, also after restarting the app (they used to come back after a
  restart). Logging out forgets them.
- **Channel points:** with the twitch.tv login, balance and bonus come from Twitch's realtime connection instead of
  being read every 5 minutes; the 5-minute read stays as the fallback while that connection isn't there.
- **Moderators' pinned message** updates the moment it changes (Twitch's realtime pin events, then one read)
  instead of every 20 seconds; the 20-second read stays as the fallback when Settings › Live events is off or the
  connection is down.
- **Ad blocking:** when the broadcaster starts an ad break, the app starts getting the ad-free backup copy right
  away, before the ads reach the stream, and the countdown knows the break's length from the start.
- **Login screen:** says to come back to the app after approving, and what to do if the button opens Twitch's app.
- Long-pressing a chat message now opens a menu (Reply, Copy, …) instead of starting a reply right away.
- **Media notification**: the Lurk button shows an incognito icon (struck through when not lurking) instead of a
  speaker, and a separate **Mute** button sits next to it: its speaker is struck through while the sound is off,
  whether muted there, in the player or by lurking.
- **Watch streak** shows only what Twitch says: it's read when the stream starts and re-checked 3 times in the first
  10 minutes (then every 5), instead of showing a 1-stream streak after 10 minutes of watching.
- **Settings › Experimental**: a page of its own for the test features (the integrity grab; Integrity token), moved
  there from the main list.
- **Stream Token** (was "Experimental stream token", with AV1 and the token proxy) and **Report minutes watched** are
  in Settings › Playback and on by default.
- **Screens move as cards**: a screen slides in over the last one with rounded corners and a shadow, and slides back
  out the same way (no more fading or stopping halfway), also under the back gesture. A stream opens as two cards,
  the player sliding down from the top and the chat up from the bottom, and parts the same way when closed.
- **Start screen gets more room**: the page's categories (e.g. Live / Activity / Offline) sit in one row at the very
  top next to the app's name and the actions. The bottom bar shows icons only, with **Settings as its last page**
  (the gear). Browse's search box appears only after tapping search. "Add channels" moved to the end of the live
  list.
- **Minimizing follows the finger**: pulling the video down shrinks it under your finger wherever you drag it, and
  the mini player stays where you let go instead of jumping back to its old corner.
- **No picture-in-picture while lurking**: leaving the app keeps the stream going without a floating window, and the
  player's PiP button is hidden while lurking (Settings › Picture-in-picture & background can allow it).
- "Back opens picture-in-picture" moved from Settings › Player to the new Picture-in-picture & background page.
- Minimizing a stream (pulling the video down, the chevron, or Back with the mini player on) now shrinks the channel screen straight into the mini window's own place and size, wherever it was dragged to, and the mini window takes over there; before, the screen slid towards the bottom edge first, then the mini window popped up somewhere else. Tapping the mini window grows the channel back out of it.
- The twitch.tv login is now first in Settings, as a card listing what it's needed for (ad-free with Turbo/subs, redeeming, auto-claim, follows, presence). Turning on auto-claim without it opens the login.
- Settings has a large title that folds into the bar as you scroll; the twitch.tv login page shows a loading bar and Back goes back within the page; the mini window has a hairline edge.
- Multi-view tiles now wait after a stall for the buffer the latency governor's raised target is meant to give (same load control as the main player), so a tile doesn't stall again right away.
- The latency target now remembers where it settled on Wi-Fi and on mobile data (for 30 minutes, per latency mode): the next channel starts there instead of re-learning from a step above the floor, so a good connection gets low latency right away and a weak one doesn't stall again to find its level.
- Switching between Wi-Fi and mobile data while watching moves the target straight to what that network held before (one step up if it isn't known yet) and drops the old network's measurements, so a handover doesn't cause a stall.
- Streams start sooner: pressing a stream card already looks up its stream, the stream is looked up alongside the channel instead of after it, the player reuses the master playlist that was just downloaded, and the connections to Twitch's playlist and video servers are opened in advance.
- The first quality of a stream comes from what the current kind of network (Wi-Fi / mobile data) managed earlier, and switching between Wi-Fi and mobile data mid-stream moves the quality estimate to the new network, so a handover doesn't stall on the old network's quality.
- A failed channel lookup is retried a few times before giving up, and no longer leaves a stream that already plays marked as failed.
- Ad blocking keeps the full quality: the backup search prefers a copy in the stream's own quality (only then a lower one, the highest found), and a backup in another quality (a 1080p copy for a 1440p stream) now plays outright in its own player instead of being spliced into the stream's ad slots. While it plays, the stream's own session goes on out of sight in its lowest quality, where pre-roll ads are fetched so Twitch moves that session on.
- **Stream previews are fresh:** pulling to refresh, the refresh button or coming back to the list after a few
  minutes loads new thumbnails (they could stay hours old before).
- **Go-live checks use less battery:** every 30 minutes by default (was 15), and not on low battery.
- **Twitch's token paste** (Settings › Ad-free with your Twitch account) moved behind "Advanced…": logging in on
  twitch.tv is the main way.
- **Log in again for new permissions** in one tap from the start screen, without logging out first.
- **Logging out** also wipes the login web view's cookies, a login still waiting for approval and the cached follows
  and moderated channels.
- **Losing the network no longer stops the stream:** it plays on from what's buffered, shows "No connection" or
  "Reconnecting…", and picks up again by itself when the network is back; if it really can't, there's a "Try
  again" button instead of a frozen picture.
- **After an ad break, a reconnect or a long stall the stream gets back to live quickly:** it skips ahead within
  what's already loaded, or jumps to live when that's far, instead of catching up for minutes.
- **Smoother switches to and from the ad-free backup stream:** the picture stays on the last frame instead of
  going black, and the catch-up state carries over.
- **Bigger, steadier buffer** when there's more to load (normal latency, after a pause or a break): the player
  keeps loading steadily instead of filling up and then running almost dry. Low latency still keeps only about a
  second, which is the point of it. Played video is freed right away and memory use is capped.
- The **refresh** button fetches a fresh stream link, and an expired link is renewed by itself.
- The video keeps its aspect ratio everywhere (it was stretched in landscape with chat beside it).
- Picture-in-picture now uses the stream's real aspect ratio, grows out of where the video is on screen, and works
  from the mini player too.
- The quality button became the player menu (qualities, audio only, low latency, info boxes, lurk mode).
- Latency figures correct for a phone clock that runs fast or slow (measured against Twitch's servers).
- Playback: player errors that aren't HTTP failures log their cause and top stack frames, so reports show where they came from.
- **Stepless catch-up:** playback now speeds up in proportion to how far behind live it is (just a touch when
  slightly behind, up to your maximum when further back) and slows down in proportion as the buffer runs low,
  gliding between speeds instead of jumping. Settings › Playback has a slider for the maximum (off to 1.5×).
- The **Speed** info box shows the real playback speed (it always said 1.00×), where it is heading while it
  changes, and a gauge of how much of the catch-up range is in use.
- **Fewer ad-break interruptions:** the "ad break" overlay no longer flickers on while the backup stream fills the
  break; the backup is found faster (kept from earlier breaks, prepared when the stream starts) and kept up to
  date every half second during a break; low latency stays on right after a break; and the stream no longer
  switches to the backup copy outright just because it runs a moment behind.
- Resuming a paused stream (from the PiP window, the notification or headphones) goes back to live. Closing the
  PiP window and returning to the app plays again at live; expanding PiP from the mini player opens the channel.
- **Look:** deeper dark mode surfaces, rounder cards and sheets, firmer titles, a LIVE pill with viewers and soft
  gradients on the player instead of dimming the picture, the streamer's avatar under the video, a pill-shaped
  chat box.
- The streak Share button (and "Claim on Twitch's page") sits on the left under the points line instead of the far right.
- Logging in now also asks for permission to see cheers (Bits) for the stream manager's activity feed, so you'll
  be asked to log in again once.
- The signed-in page's cookie handling (`WebSessionCookies`) can also use a WebView profile of its own where the
  phone supports it, with its own crash marker swept at start (used by the presence page).
- **Smoother app:** screens slide and fade into each other, a channel rises in from below and sinks back into the
  mini player (which now grows out of its corner instead of popping up), list items glide to their new places when
  lists refresh, previews and pictures fade in, the tab bar's highlight follows your swipe, and banners grow instead
  of pushing things around. All short; with Android's "Remove animations" setting everything appears at once.
- The channel screen keeps room for the title, tags and Follow button while the channel loads, so nothing jumps.
- Sideways swipes on the start screen are split and follow the bars: with the tab bar at the bottom, the bottom half changes pages and the top half the categories (their bar is on top); with the tab bar on top, the top half changes pages. Settings › Start screen › Swipe zones moves the line (20–80 %), and "Invert swipe zones" turns that around (the old "Categories in the top zone" switch is reset).
- Landscape: the stream info bar over the video (title, category, viewers, tags) is bright and readable instead of dimmed by the controls' shade.
- The Moderation tab is now called Mod, and shows only when a channel you moderate was live in the last 30 days (your own channel no longer counts).
- Screens slide in as cards: the new one covers the old from the side (back reverses it); a channel slides up from the bottom.
- The player's volume slider is slimmer.
- The stream no longer pauses when another app plays sound, by default (Settings › Playback; calls still pause it).
- Faster, gentler recovery from a frozen player: playback that stops with video buffered is nudged after 2 s without skipping anything; a jump to live only when nothing arrives for 5 s; a slow but loading connection is left to load.
- With a twitch.tv login, the stream note now says why Twitch didn't take it: an expired login (log in again) or an integrity check, instead of one generic line.
- Twitch presence no longer shows a tile over the app: its page runs hidden behind the app's screens. A channel's ⋮ menu › "Show Twitch presence" opens its panel (page, time, data, Stop); a note says when the page fails, with Retry.
- **Tenor links animate:** with GIF previews on, a Tenor page link shows the animated GIF instead of a still.
- **Ad-free detection** with the twitch.tv login also asks Twitch whether you're subscribed to the channel or have
  Turbo, the way twitch.tv does for its Subscribe button; it fills in when the stream's token doesn't say.

### Fixed
- Back (button or gesture) while typing in the chat box closes the keyboard and clears the box's focus instead of leaving the stream.
- The watch streak count updates as soon as Twitch pays the streak bonus, instead of only after leaving and reopening the stream (or up to 5 minutes later).
- Announcement cards (and other chat event cards without Twitch text) now start with a capital letter ("Announcement", not "announcement").
- Stream cards two per row: tags that don't fit go into the "+N" chip instead of showing as empty or cut-off pills.
- A half-written chat message is kept while the stream goes on in picture-in-picture or the mini player, and is back in the chat box when you return. Leaving the stream or switching channels drops it.
- Touching anywhere outside the chat box (player, chat) now drops its focus, so the cursor stops blinking.
- In Shared Chat, a message's 7TV/BTTV/FFZ emotes are those of the channel it was sent in, not the one you're
  watching.
- Twitch emotes downloaded ahead of time and the ones in the picker are now the same images chat shows, instead of
  a second copy in another format.
- Emote picker: Recently used and Most used fill their last row instead of leaving a gap (shown count rounds up to whole rows).
- Emote info in landscape on phones opens all the way, with the emote beside its details, so everything shows without swiping up.
- A long game name under the stream title no longer pushes the viewer count and stream time off the end; the game name is cut short instead (portrait and landscape).
- Ad segments without a title in a stream that titles its own segments are now recognised as ads, and an ad marker
  without an end no longer cuts the rest of the stream.
- Adapt to connection: a channel whose own stream struggles no longer leaves a higher latency on the next channels you open. What one channel needed is kept for that channel; others only start from it when it showed up on at least two channels.
- **Reply in the multi-view chat:** long-press › Reply now answers the message, in the channel it was written in,
  with "Replying to @name in Channel" over the input (it did nothing before).
- **Login on phones with Twitch's app installed** (seen on a Samsung Galaxy S26 Ultra): "Open Twitch to approve"
  opened Twitch's own app, or nothing, instead of the browser, so the code could never be approved. The approval
  page now always opens in the phone's browser.
- **Login lost while approving:** if the phone closed the app in the background (Samsung does this readily), the
  approval was thrown away. The app now keeps the code and carries on waiting when it's reopened. A dropped
  connection while waiting no longer ends the login either.
- **twitch.tv/activate and other non-channel links** that reach the app go on to the browser instead of opening a
  channel with that name. Without a browser, the login screen says to go to twitch.tv/activate on another device
  instead of crashing.
- The chat no longer shows the screen underneath through it while the channel screen opens, closes or shrinks
  into the mini player.
- **Multi-view keeps its layout** when the chat is open or the keyboard is up: Grid, Focus and Stack now shrink as a
  whole (tiles stay 16:9, centred) instead of squashing the tiles or pushing Focus's small streams out of sight.
  Focus always shows one large stream with a strip of small ones, also with two streams.
- Multi-view chat box: a long channel name no longer squeezes the text field to a sliver (its hint wrapped a letter a
  line and typed text went out of sight); long names and the reply line end in "…".
- Multi-view in landscape keeps the tiles' names and the chat box clear of the camera cutout.
- Twitch presence's hidden page can no longer show through the app (drawn nearly transparent, offscreen).
- Minimizing a stream shows the screen under it while it shrinks, instead of an empty page: the screen under it is
  back for real as soon as the shrink starts (no picture of it that could come back blank).
- Small or oddly shaped screens (split screen, foldables, large text): the video takes at most under half the height
  in portrait and the landscape chat at most about 40% of the width, so the chat box stays on screen; the start
  screen's top row leaves out the app's name when narrow, and the lists and the top tab bar start under the top row
  however tall large text makes it.
- Power-ups bought with Bits show the Bits diamond in chat, never the points star.
- Rewards: Bits power-ups (Gigantify an emote, message effects, on-screen celebrations, custom power-ups) no longer
  show up among the channel point rewards or as point redemptions in chat; the Power-ups tab lists them under "For
  Bits" with their Bits price when Twitch gives it.
- Power-ups the streamer left at Twitch's default cost showed 0 points; they show the real cost now.
- "Redeem without asking" stays on once turned on, instead of switching off each time the rewards open.
- Browse › Top categories: every row is centred on the screen, the last, shorter one too, with centred names.
- Watch streak reminders no longer take 10 minutes of watching in the app as proof the streak was kept: with the
  twitch.tv login, the streak count is read again 30 minutes after a stream counted as watched, and if it hasn't gone
  up since before the stream, you're reminded once more. A stream restarted within 30 minutes counts as the same
  stream (as Twitch counts it): no second reminder for it.
- twitch.tv login inside the app: the old cookies were wiped while the login page was already loading, which also removed the session and anti-bot cookies Twitch sets on the way, so logging in failed. The page now loads only after the wipe, the login cookie is looked for every second (Twitch's page can set it without a page change), cross-site cookies from passport.twitch.tv are accepted, and the page no longer reveals it runs in an app (user agent, X-Requested-With). The same hardening applies to the in-app account login.
- A tall pinned message (or several banners at once, or the keyboard) could push the chat box off the screen: the chat box and mod bar now always keep their room, and banners take at most half of the chat area and scroll beyond that.
- Latency shown several seconds (or more) too high after the streamer's connection dropped and came back, with the catch-up chasing a target it could never reach (and the target raised for late "arrivals"): the player timed the stream from the first program time it saw plus segment durations, which keeps the outage in. Latency, catch-up and segment arrival times now use Twitch's own program time of each segment; the debug log notes such a jump.
- The login page's client hints (Sec-CH-UA) no longer say "Android WebView" while the user agent says Chrome, a mismatch Twitch's bot check can answer with a blank page; the login web views now log page loads, load errors and script errors to the debug report.
- Crash opening the emote picker when a channel's 7TV set has the same emote twice (or 7TV sets overlap).
- The in-app twitch.tv login no longer calls WebView's deprecated, restricted X-Requested-With allow-list (the header is no longer sent anyway); lint now passes with no issues.
- Popping and sound out of step with the picture during ad blocking (worst on 1440p streams): another quality's segments spliced into the stream's ad slots are another encoder's, with other timestamps and sound. Besides no longer splicing those, the sound now stays on the picture's clock across any splice: overlaps (sound that starts before the last ended) are dropped, gaps filled with silence, and the sound fades in over a few milliseconds there. Media3 itself only re-aligns jumps over 200 ms, so smaller ones used to leave the sound up to 0.2 s off until the next big jump.
- Pops and crackles in the sound while the player catches up to live (or eases off): each change of the catch-up speed made Media3 drain and restart its speed processor (Sonic), breaking the waveform, and the speed changes up to twice a second. The speed now goes to Android's own audio output (AudioTrack playback parameters), which changes it inside the stream without dropping anything. Applies to the main player and the multi-view tiles.
- twitch.tv login page staying blank: the page no longer waits forever for the old cookies to be wiped (it loads after 2 s at the latest); a page that draws nothing for 8 s is reloaded once with WebView's own identity instead of Chrome's (kept for the rest of the app's run), and if it stays blank a card offers Reload and the other ways in. Links to Google/Apple sign-in, other sites and other apps no longer leave the twitch.tv login web view (as in the app login's).
- **Expired or revoked logins** (after 30 days unused, or disconnected on twitch.tv) no longer just drop you on the
  login screen: it says what happened and logs you in again with one tap.
- **New permissions are noticed** from what Twitch reports for the login, not only from what was asked at login.
- **Crash when scrolling the emote picker quickly** while a channel's emotes were still loading: a 7TV emote listed twice (one emote under two names, or the channel's set loaded twice) made the picker show the same emote twice, which crashed it. Each emote now appears once per group.
- **Start screen tab bar on narrow screens or with large text:** tab names no longer wrap onto a second line ("Moderatio/n"). When they don't all fit, only the selected tab shows its name, and if even that doesn't fit, the tabs show icons only.
- Entering and leaving picture-in-picture no longer flashes black: the video surface is kept rather than rebuilt,
  on the channel screen and from the mini player, and the PiP window grows out of the picture itself.
- In low latency, Auto quality no longer slides down to the lowest quality: segments that arrive at the speed
  they're broadcast aren't taken for a slow connection any more.
- Streams were 9-11 s behind live: Twitch announces 6-second segments in its playlists (they're 2 s), so the
  player only looked for new ones every 6 s. It now reloads them every 2 s.
- **Audio only** now really loads only the audio. Before, the picture was hidden but the player kept downloading
  the best video quality.
- Playback: a player error that comes back a few seconds after every restart no longer retries forever at "attempt 1"; the retry count starts over only after 30 s of steady playback, so it reaches Try again.
- Twitch presence: its hidden page no longer shows through behind the chat while watching a stream.
- Running `scripts\build.ps1` again in the same PowerShell window after a pull now gets the latest commits again (it skipped the pull).
- Raids: following a raid (automatically or with "Go now") opens the raided channel again; it used to stay on the channel that raided. Back from there skips the raiding channel and goes to where you were before it. Opening another channel from a channel screen works again too.
- Report minutes watched works with ad-blocking DNS (AdGuard and the like): when the phone's DNS blocks Twitch's analytics address, the report looks it up over HTTPS (Cloudflare, then Google) instead.
- Channel points row: a problem and its "Claim on Twitch's page" button get their own line instead of being squeezed into a column of letters; the streak text stays on one line.
- Multi-view: the "Multi-view" title is left out where it doesn't fit (portrait) instead of wrapping one letter per line.
- Watch streak text matches Twitch: a streak starting from 0 shows as "1-stream streak" once the stream counts (10 minutes in) instead of only after reopening it, and a broken streak no longer keeps showing its old number.
- Watch streaks: a new streak ("1-stream streak") shows while you watch, within about a minute of Twitch counting the stream, instead of only after leaving and reopening the channel.
- Watch streaks: in channels with watch streaks turned off, the app no longer says you kept your streak (chat card, notification, "Watch streak kept" in the points line) when Twitch sends a streak bonus event there anyway.
- Sharing a watch streak with a message puts the message in the streak notice, as on Twitch's website, instead of posting it as a separate chat message.
- Watch streak shares in chat (yours and others') show as streak cards with the flame, as intended; over the usual chat connection they showed as a plain notice with a star.
- Subscribed channels play directly from Twitch instead of through the proxy when Twitch confirms the subscription, even though its playback token says "not subscribed" (it now does for subscribers too, without serving them ads).
- Browse › Top categories: the box art grid spreads across the full width, lined up with the title (in portrait the spare space all sat on the right).
- **Emotes in the user card:** the messages listed on someone's user card now show emotes (Twitch, 7TV, BTTV and
  FFZ, animated) and badges like the chat does, also for moderators' cards.
- Twitch presence no longer gets stuck behind Twitch's cookie banner or its mature-content / content warning: the hidden page clicks through them (refusing optional cookies where offered).
- The app no longer closes when the web page behind automatic channel-point claims crashes (it can on low memory, and on GrapheneOS's Vanadium as on any WebView).
- Logging in inside the app no longer shows a blank twitch.tv page: the page was laid out with no height (Android's WebView, also Vanadium's on GrapheneOS). Same fix for the channel page and Twitch presence.
- A stream Twitch refused with "failed integrity check" no longer shows as "No channel called …", and isn't asked for again when it can't work.
- In picture-in-picture, the "Chat stays connected" notification no longer names a disconnect time that doesn't apply: chat stays connected while the window is open, and the time starts once it closes. Its Disconnect button now works there too.
- Emotes (Twitch, 7TV, BTTV, FFZ) now show as images in the viewer's message on event cards: subs, resubs, announcements, watch streaks and the rest, instead of as plain words.
- Playback no longer fails over and over ("Player error … IndexOutOfBoundsException", Try again not helping) when an ad break starts on a low-latency stream: segments the player had already been given stay in the playlist while the break's ads are left out (multi-view tiles too).

### Developer
- Kotlin + Jetpack Compose, Hilt, Media3; Twitch code in the plain-Kotlin `core/twitch` module with unit tests.
- One-click scripts for building, testing, installing, signing and publishing (see README › Scripts), and GitHub
  workflows for releases (tag push) and on-demand preview builds.
- `RoomEmotes` (core): per-room third-party emote indexes, `resolve(event)` uses `sourceChannelId ?: channelId`.
  `EmoteCatalog`, `EmoteUsage`, `GifLinks`, `HelixClient.getChannelEmotes/getGlobalEmotes`, conditional
  re-checks (`EmoteSource.fetchIfChanged`), `EmoteSetStore` for sets on disk.
- `background/BackgroundDownloads.kt`: the Wi-Fi-only setting, WorkManager constraints and "in active use" check
  for any background download work. `channels/LiveSeen.kt`: when followed/saved channels were last live.
- Room database (`moderation.db`, schema in `app/schemas/`) for chat history of moderated channels (14 days, at
  most 200,000 messages), private mod notes and the cached list of moderated channels.
- Helix moderation endpoints as extension functions (`helix/HelixModeration.kt`), moderation EventSub types
  (`channel.moderate` v2, `automod.message.hold`/`update` v2, unban requests, suspicious users, shield mode) with
  typed models, and tests for request shapes, event parsing, command parsing, the spike detector and bulk bans.
- `core/twitch`: stream-manager Helix endpoints (`helix/HelixStreamManager.kt`), typed EventSub events for the
  own channel (`stream/StreamEvents.kt`), stream info presets (`stream/StreamPreset.kt`) and an obs-websocket v5
  client (`obs/`), with tests against a local mock server.
- Network security config: plain `ws://` is allowed for the OBS connection (address typed in by the user), while
  all Twitch domains stay HTTPS-only.
- `core/twitch/.../emotes/`: providers for 7TV (v3), BTTV (cached v3) and FFZ (v1) in one `Emote` model,
  `EmoteRepository` (in-memory cache, 30 min, keeps old emotes when a refresh fails), `EmoteIndex` (precedence and
  word matching into the new `Fragment.ThirdPartyEmote`), and `HelixClient.getUserEmotes`. Tests use trimmed real
  API responses in `core/twitch/src/test/resources/emotes/`.

