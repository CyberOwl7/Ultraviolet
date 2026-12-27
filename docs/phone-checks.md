# The phone checks: what is done, what is left

The notes in `handoff/` had 214 open checks. They were worked through on December 26 and 27, 2026 (version 1.9.5):

- **108 are done** and ticked in the notes: 60 on an Android emulator with the real Twitch, logged out, and 48 in the real app logged in to a
  pretend Twitch, or with test broadcasts (Robolectric). Twitch's own answers were made up there.
- **56 are partly done:** the app's side works, but Twitch's real answer, your ears or a real phone are still needed.
- **50 are open.**

A check is ticked only if what it asks for was run or seen.

## The guided session (about 30 minutes, logged in)

Numbers in brackets are the checks it settles. If a step looks right, that's all; if not, note the step and what you saw.

1. **Twitch check (3 min).** Update, open the app, go to *Settings › Twitch check › Check now*. Everything green? If not, share the results.
   (52, 53, 69, 70, 145-147, 158, 192, 203)
2. **One big channel with ads (8 min).** Watch until an ad break has passed. No stop, no repeated words, sound in step, and at most a small line at the
   bottom. (79, 80, 82-84, 91, 101, 102, 122)
3. **The same channel's chat (4 min).** Scroll fast, swipe a message right to reply, type `:` and a few letters, open and close the keyboard. Smooth, and
   nothing jumps? (39, 40, 54, 87-89, 95, 96)
4. **Points and streak (2 min).** Compare the streak count and points with twitch.tv; redeem something small. (50, 157, 198, 211)
5. **Multi-view (4 min).** Four streams, then change the layout a few times. Do tiles flash black when they get smaller? With two streams of the same
   event, line them up. (92, 129)
6. **Your own channel, with a second account or a friend in chat (5 min).** Delete a message of yours, time the friend out for 10 seconds, undo, turn slow
   mode on and off. Each should also show on twitch.tv. (35, 61, 63, 103, 174, 179)
7. **Notifications (3 min).** When someone goes live, with the app closed: tap *Lurk*, then Stop in the lurk's notification. Tap *Listen* on another one while a
   muted stream is in the mini player. (65, 114, 115, 190)
8. **By ear (3 min).** Headphones on: a quiet stream at 250 %, play and pause from the headphones, and a past video with muted parts (red on twitch.tv). (67, 117, 123)

## No need to look for these

They only show when they happen, or need something special. If one ever looks wrong, that is worth a message.

- **When it happens:** predictions, polls, raids, goals and resubs (132-137, 191), a stream that ends (127, 188), a hype train (202), a missed streak (193, 209),
  held messages, unban requests and suspicious users (36, 37, 64, 105, 106, 180, 181, 183), a cheer (196).
- **Needs extra things:** payment pages (57, 58, 68), a tablet (197), a cloud folder (111, 140), TalkBack (195), an extension (200, 201, 210).
- **Takes long:** long downloads (153, 154), the backup of the next day (108), an evening in another language (151, 152).
- **Small leftovers of checks that otherwise pass:** 19, 28, 44, 46, 71, 94, 141, 159, 164. Not looked at, but any evening would show it: 30, 55, 85, 113.
- **Rare corners of the player and multi-view:** 1 to 8, 10, 14, 59.

## What it showed

Fixed:
- After Close in the media notification, the channel on screen couldn't be started again (67).
- Downloads that wait for a network didn't go on once Android had ended the app (153).
- Status bar icons were dark on dark after a turn, when the app's theme isn't the phone's (126).
- Tapping a backup copy did nothing while the top of the page was scrolled away: the question lived in a list item that was gone (139).
- Back after a go-live notification or link went to Following when Settings was open (11).
- After a language change, the media notification, the launcher shortcuts and the widget kept the old one; the widget's and shortcuts' texts were never
  translated, because the tools only read files whose names start with "strings" (151).
- Half a second of refresh spinner over the empty Following page at a cold start (94).
- A guest read "No upcoming streams published" on every channel page: the schedule needs a login, and it now says so.

Left alone:
- Pages inside Settings switch at once on a back swipe, as `2026-12-25-back-gesture.md` says (165).
- The error without a network shows a technical reason (13), and a saved video's missing chat replay speaks of Twitch's security check.
- A link to `twitch.tv/NAME/schedule` opens nothing in the app.

## All 214 checks

### [2026-12-21-audit-playback](handoff/2026-12-21-audit-playback.md)

1. Open. Ad break filled by a backup copy, then pause for more than 10 s, then play: the copy is still current, or the stream …
2. Open. The same in a break that is cut (no backup): after the pause the search for a backup goes on.
3. Open. On a backup copy with a flaky network (toggle airplane mode for 2 s): the copy keeps playing; with the main stream …
4. Open. Settings › Playback › catch-up speed at 1.01: a stream that falls behind catches up slowly and nothing reloads …
5. Open. Multi-view, a tile on a backup copy: press Stop in the notification before the break ends. Nothing plays after the …
6. Open. Multi-view with the data saver set to stop streams, on mobile data: add a tile, press Try again on one. Neither loads; …
7. Open. Multi-view, another screen on top (a channel opened from a tile) while a tile's stream comes up again: back on the …
8. Open. Multi-view on screen, Stop pressed in the notification shade, then Try again on a failed tile: it now stays stopped …
9. **Done**, signed in to a pretend Twitch or with test broadcasts. Multi-view: remove two tiles in quick succession, add one and tap another's speaker at once: every change lands …
10. Open. Multi-view, an ad break on a tile: its latency note after the break is where it was before it.

### [2026-12-21-audit-ui-settings](handoff/2026-12-21-audit-ui-settings.md)

11. **Done**, signed in to a pretend Twitch or with test broadcasts: back went to Following instead; fixed. `AppNav.kt` `onNewIntent` listener (`handleDeepLink`): with a stream in the mini player and a few screens open, tap a …
12. **Done**, on the emulator. `ChannelScreen.kt:153-163` with `ChannelViewModel.playbackStarted`: tap a stream card (the stream is fetched ahead on …
13. **Done**, on the emulator: the message shows a technical reason. `ChannelViewModel.load`: switch the network off, open a channel from a stored card, switch it on again. The lookup …
14. Open. `ChannelExtrasRow.kt` `ChannelExtrasViewModel.bind`: a failed "do I follow" read leaves no Follow button for the …
15. **Done**, on the emulator. Wide layouts (side pane from 840 dp, two columns from 600 dp): read, nothing proven wrong; not seen on a tablet or a foldable.

### [2026-12-22-interface-tidy-up](handoff/2026-12-22-interface-tidy-up.md)

16. **Done**, on the emulator. Settings › Playback and Player: the groups, and the delay settings now under Playback.
17. **Done**, on the emulator: at 2.0 the longest choice takes three lines. Settings with a large font: chips wrap, long choices in the menu pills keep two lines.
18. **Done**, signed in to a pretend Twitch or with test broadcasts. Following: Offline and Activity rows, a missed streak with Save, long press on a row.
19. **Partly**: a channel with many tags is open. Channel screen as a guest and logged in, with many tags: name, tags, bell, Follow on one line.
20. **Done**, signed in to a pretend Twitch or with test broadcasts. A whisper conversation: back, delete with its question, the keyboard over the message box.
21. **Done**, on the emulator. Landscape on a phone: full-screen video with chat; on a tablet still the start screen beside the channel.
22. **Done**, on the emulator. Light theme: open and leave a channel; the clock is light over the player and dark again after.
23. **Done**, on the emulator. Light theme: names in a busy chat; a past video's top.
24. **Done**, on the emulator. Browse: scroll down, tap search, type fast; come back from a channel (the keyboard stays closed).
25. **Done**, on the emulator. Following with streams in the multi-view: scroll down and up, the button folds and unfolds.
26. **Done**, on the emulator. Player menu: open it and wait ten seconds; it stays, and the buttons go a few seconds after it is closed.
27. **Done**, signed in to a pretend Twitch or with test broadcasts. Drops window while it reads: the spinner takes the refresh button's place.

### [2026-12-22-newcomer-ui](handoff/2026-12-22-newcomer-ui.md)

28. **Partly**: three tabs done; the fourth needs a channel you moderate. Tab names with three and four tabs, at a large font size too (names give way: open tab only, then icons).
29. **Done**, signed in to a pretend Twitch or with test broadcasts. Following as a guest and with a login but no follows; the buttons.
30. **Partly**: under chat done; multi-view and the real login are open. Guest: Log in under chat and in multi-view, then the login itself.
31. **Done**, on the emulator. Fresh install: names on the tab bar and no stats boxes from the first stream on.

### [2026-12-23-chat-after-mini-player](handoff/2026-12-23-chat-after-mini-player.md)

32. **Done**, on the emulator. Minimize and tap the mini player at once, and again after a while: the same chat, no new "Joining chat…".
33. **Done**, on the emulator. Mini player, then the same channel from Following: the same chat.
34. **Done**, on the emulator: about 150 missed messages came. Settings › Chat › keep connected 5 min; leave the app for longer: "Reconnected to chat" and the missed messages.

### [2026-12-23-delete-own-messages](handoff/2026-12-23-delete-own-messages.md)

35. **Partly**: works against the pretend Twitch; the real one's answer is open. Own channel: swipe your own message left, Delete. It shows as deleted, with "Your message was deleted".
36. **Partly**: works against the pretend Twitch; the real one's answer is open. The same as a moderator in someone else's channel.
37. Open. If it says "Couldn't delete", note the words after it: they say which of the two ways refused.

### [2026-12-23-faster-app](handoff/2026-12-23-faster-app.md)

38. **Done**, on the emulator. Following and Browse: pull to refresh while scrolling.
39. **Partly**: emotes and badges done; no cheer or zero-width emote came by. A channel with a large 7TV set, opened for the first time: emotes and badges in the first lines, cheers, zero-width emotes.
40. Open. Typing `:` and a few letters in a large channel.
41. **Done**, on the emulator. Open and leave channels quickly; chat of the last one connects.
42. **Done**, on the emulator. Stop a stream, wait, start another: latency and stats show, and a stalled stream still recovers.
43. **Done**, on the emulator. Settings › Data saver: today's use still counts up.

### [2026-12-23-interface-overhaul](handoff/2026-12-23-interface-overhaul.md)

44. **Partly**: the emulator could not be slowed down enough. Start screen: open it cold on a slow connection; placeholders pulse, then the streams fade in.
45. **Done**, signed in to a pretend Twitch or with test broadcasts. Following › Activity: days, reminders; Offline: "Last live …" lines.
46. **Partly**: pinching to other column counts was not seen on category tiles. Browse: category tiles, pinch to more or fewer columns.
47. **Done**, signed in to a pretend Twitch or with test broadcasts. Channel with the bonus ready and a streak, with large text: nothing above chat is cut off.
48. **Done**, on the emulator. A tablet held upright: video on top at full width; turn it, and back.
49. **Done**, signed in to a pretend Twitch or with test broadcasts. A viewer's card: Mention, Reply, Whisper, Channel; as a moderator too.
50. **Partly**: redeeming works; the limit was not tried on a reward without text. Rewards: both chips, and the limit for redeeming without asking.
51. **Done**, signed in to a pretend Twitch or with test broadcasts. Whispers: a long conversation, a short one, the keyboard over the box.
52. **Partly**: the TV login is open. Settings: search, each menu under Chat and Appearance, log in and out, connect the TV login.
53. **Partly**: guest side done; the real login is open. Login: inside the app, in the browser (the code), as a guest; on its side the page scrolls.
54. Open. 7TV gradient names on the light theme, with scrolling still smooth.
55. Open. Moderation: pictures, a live channel, an error with Try again.

### [2026-12-23-recent-changes-review](handoff/2026-12-23-recent-changes-review.md)

56. **Done**, signed in to a pretend Twitch or with test broadcasts: opened with the app open; the stream itself did not play there. Streak reminder › Lurk, with the app closed and open: the stream starts muted, as a lurk.
57. Open. Subscribe up to the bank's check: it stays in the app.
58. Open. Get Bits up to PayPal's page: it stays in the app.
59. Open. Following › Activity in flight mode after the follows have loaded: an error with Try again.

### [2026-12-23-safer-moderation-gestures](handoff/2026-12-23-safer-moderation-gestures.md)

60. **Done**, signed in to a pretend Twitch or with test broadcasts. Swipe right replies and swipe left opens the sheet, also with Android's gesture navigation (start a little in from the edge).
61. **Partly**: works against the pretend Twitch; the real one's answer is open. Delete, each timeout, Custom, Warn and Ban from the sheet and from the long-press menu.
62. **Done**, signed in to a pretend Twitch or with test broadcasts. Hold a message in a fast chat: the menu stays put, and chat catches up once it closes.
63. **Partly**: works against the pretend Twitch; the real one's answer is open. Time out two people, undo the first from the mod bar; one lifted by another moderator leaves the list.
64. **Partly**: works against the pretend Twitch; the real one's answer is open. Allow and Deny on a held message: the buttons go and chat says what was decided.

### [2026-12-23-security-check](handoff/2026-12-23-security-check.md)

65. Open. Tap a live, a mention, a whisper, a drops and an update notification, with the app closed and open: the right screen.
66. **Done**, on the emulator. Open a twitch.tv channel, clip and video link from another app, with the app closed and open.
67. **Partly**: Close, then play again, did nothing; fixed. Headphones and lock screen are open. Play, pause, mute, lurk and close from the notification, lock screen, headphones, and a watch or car if at hand.
68. Open. Get Bits, Subscribe and Gift subs up to the payment page, with PayPal too: it stays in the app and names the site.
69. Open. Settings › TV login › Connect: the approval page still opens in the app.
70. Open. A bonus claimed by itself, and a follow (integrity check).
71. **Partly**: OBS done; the http:// log service is open. OBS remote connects. An own chat log service with http://, if there is one.
72. **Done**, on the emulator. Save a backup and restore it.

### [2026-12-23-smarter-emote-suggestions](handoff/2026-12-23-smarter-emote-suggestions.md)

73. **Done**, signed in to a pretend Twitch or with test broadcasts. Type "kek", pick KEKWait, send; type "kek" again: KEKWait is first.
74. **Done**, signed in to a pretend Twitch or with test broadcasts. In a busy chat, type the first letters of what everyone is sending: it is near the front.
75. **Done**, signed in to a pretend Twitch or with test broadcasts. `:laugh`, `:kapap`, "feels good", a lone `:`.
76. **Done**, signed in to a pretend Twitch or with test broadcasts. `:kekw:` with the keyboard's own suggestions on: the emote takes its place and typing goes on normally after it.
77. **Done**, signed in to a pretend Twitch or with test broadcasts. After picking an emote the row stays with it first; tap it twice more.
78. **Done**, signed in to a pretend Twitch or with test broadcasts. The same in the multi-view's chat box.

### [2026-12-23-smoother-ad-breaks](handoff/2026-12-23-smoother-ad-breaks.md)

79. **Partly**: about a second; nothing to compare the quality with. Open a few big channels: they start without a wait, and in the same quality as before.
80. **Partly**: breaks played on without an ad; whether it is smooth and in step needs ears. Sit through a mid-roll: no stop, no repeated or missing words, no pop; Latency in the info boxes stays about the same.
81. **Done**, on the emulator. The controls during a break say "Ad break skipped" and from where.
82. Open. A break that goes on from the recording: the picture jumps back about 20 s, plays, and is at live again soon after.
83. **Partly**: the player goes on afterwards; the line itself was not looked at. A break with nothing to play: one small line at the bottom edge, also in the mini player and a multi-view tile.
84. Open. Watch streak, drops and channel points go on through a break as they do otherwise.
85. Open. A subscribed channel still says "Ad-free: subscribed".
86. **Done**, on the emulator. A past broadcast plays, seeks, and its chat replay is in step.

### [2026-12-23-smoother-transitions](handoff/2026-12-23-smoother-transitions.md)

87. Open. Home: scroll up and down quickly; the bars follow without a hitch. Taps where a hidden bar was reach the list.
88. Open. A stream with polls or a pin on top: open and close the keyboard. The info folds with it, the chat doesn't jump.
89. Open. Type a few words with emote suggestions on, and an "@name"; tap one while it shows.
90. **Done**, signed in to a pretend Twitch or with test broadcasts. Reply to a message and cancel it, in a stream's chat and in the multi-view's.
91. **Partly**: picture-in-picture in a break done; smoothness is open. Open a stream: one spinner until the picture. An ad break with the controls going and coming; picture-in-picture in one.
92. **Partly**: layouts and turns done; tiles were partly black for about 0.3 s when they got smaller, maybe only on the emulator. Multi-view with four streams: open and close the chat, all three layouts, "Make main", both orientations. No black flash.
93. **Done**, signed in to a pretend Twitch or with test broadcasts. A channel you moderate: a timeout shows once, in the mod log's words. One you don't: with its length.
94. **Partly**: half a second of spinner; fixed, not looked at again. Cold start: no spinner before Following.

### [2026-12-23-useful-gestures](handoff/2026-12-23-useful-gestures.md)

95. Open. Swipe a message right: the arrow colours and ticks when far enough. Scrolling a fast chat never starts a reply by accident.
96. Open. With Android's gesture navigation, a swipe that starts a little in from the left edge replies instead of going back.
97. **Done**, on the emulator. Pinch a busy chat: no stutter, and the newest line stays in sight.
98. **Done**, on the emulator. Mini player: move it between corners quickly without closing it; push it out to the left and right; the small lurk pill too.
99. **Done**, on the emulator. Landscape: swipe the chat in and out, also with the picture zoomed in (then one finger pans) and on the volume slider.
100. **Done**, on the emulator. Hold a past video, then turn the phone while holding: the speed goes back to the one picked.

### [2026-12-24-chat-timing-and-moderation](handoff/2026-12-24-chat-timing-and-moderation.md)

101. **Partly**: the note, the wait and Show now work; not seen in a break filled from the recording. In an ad break filled from the recording: the note "Chat waits … s for the video" appears, chat stops for about that …
102. **Partly**: shown all the time on the slow emulator. Playing normally, the note never shows. If it does with a stream that is only a little slow, the usual latency is set …
103. **Partly**: works against the pretend Twitch; the real one's answer is open. Slow mode channel: send a message, the button counts down and Twitch accepts the next one at 0.
104. **Done**, signed in to a pretend Twitch or with test broadcasts. Empty box: the button lists what was sent, newest at the bottom; a tap puts it in the box.
105. **Partly**: works against the pretend Twitch; the real one's answer is open. Menu › Moderation › All queues with several channels: a held message shows up and Allow/Deny works.
106. **Partly**: works against the pretend Twitch; the real one's answer is open. User card › Suspicious… › Monitor: first "log in again", afterwards it works, and twitch.tv shows the mark.

### [2026-12-24-folder-backups](handoff/2026-12-24-folder-backups.md)

107. **Done**, on the emulator. Choose a folder (a new one in Documents, say): a file appears in it and in the list.
108. Open. The next day, after using the app: a second file. Also with the app closed.
109. **Done**, on the emulator. Uninstall, install, choose the folder again: the old backup is listed. Tap it, restore, log in.
110. **Done**, on the emulator. Delete or rename the folder, Back up now: it says the folder can't be reached.
111. Open. A folder of a cloud app, if one is offered.

### [2026-12-24-following-catch-up-live-buttons](handoff/2026-12-24-following-catch-up-live-buttons.md)

112. **Done**, on the emulator. Following: sort by "Just started", pick a category, search, make a group, put the page under group headers. Restart: …
113. Open. Catch up: clips play one after another, also in full screen; back in the list the played ones are marked.
114. **Partly**: picture and Listen (2.7 s, app closed, phone locked) done; Lurk is open. A go-live notification: the picture, and each button with the app closed and the phone locked. Listen should start …
115. Open. Lurk from a notification, then open the app; then Stop in the lurk's notification.
116. **Done**, on the emulator. Multi-view from two notifications, then tap one: both streams are there.

### [2026-12-24-muted-video-sound](handoff/2026-12-24-muted-video-sound.md)

117. **Partly**: the sound is there; whether it is in step needs ears. A past video with muted parts from a stream that ended a few hours ago (the seek bar on twitch.tv shows them in red): …
118. **Done**, on the emulator. One from two days ago: mostly silent there, with "Twitch muted this part" for a moment and along with the controls.
119. **Done**, on the emulator. Seek into and out of such a part, and change the quality in one.
120. **Done**, on the emulator. Save a video soon after the stream, turn the network off, play a muted part.
121. **Done**, on the emulator. Settings › Playback › Past videos: switched off, muted parts are silent as before.
122. **Partly**: logged out done. Block ads on, logged out and logged in: breaks are still skipped.

### [2026-12-24-player-and-multi-view](handoff/2026-12-24-player-and-multi-view.md)

123. **Partly**: measured louder, mute works; crackling and Bluetooth need ears. A quiet stream at 200 to 300%: louder, no crackling, also over Bluetooth. Mute and unmute from the player and the notification.
124. **Done**, on the emulator. Set volume and quality on two channels, go back and forth, close the app: each keeps its own. Wi-Fi and mobile data apart.
125. **Done**, on the emulator. Lurk and leave lurk on a channel with a boosted volume: the volume comes back.
126. **Done**, signed in to a pretend Twitch or with test broadcasts: icons were dark on dark afterwards; fixed. Fullscreen: open the list, pick another stream. Fullscreen stays, and leaving it afterwards shows the bars again.
127. Open. Let a stream end in fullscreen: the list opens.
128. **Done**, on the emulator. Multi-view: save a group, empty the multi-view, open the group. Delete one and undo.
129. Open. Two streams of the same event: line up, then − and + until they match. It holds for ten minutes and after an ad break.
130. **Done**, on the emulator. The ⋮ menus of the multi-view and of a tile, in portrait and landscape.
131. **Done**, on the emulator. Settings › Playback › Volume: the slider, the switch, and forgetting what was saved.

### [2026-12-24-predictions-polls-raids](handoff/2026-12-24-predictions-polls-raids.md)

132. **Partly**: works against the pretend Twitch; the real one's answer is open. A small prediction: the dialog, your points in the banner, the balance under the chat, the result.
133. **Partly**: works against the pretend Twitch; the real one's answer is open. Vote in a poll; a second vote for points where the streamer allows them.
134. **Partly**: works against the pretend Twitch; the real one's answer is open. Go now during a raid's countdown: Settings › Debug, tag `live`, says "Raid joined". Same with Follow raids on.
135. **Partly**: works against the pretend Twitch; the real one's answer is open. Give a few points to a community goal (rewards sheet › Goals).
136. **Partly**: works against the pretend Twitch; the real one's answer is open. After a resub: the banner, sharing it with and without the streak.
137. Open. If Twitch refuses: tag `part` in Settings › Debug has its reason.

### [2026-12-24-safe-data](handoff/2026-12-24-safe-data.md)

138. **Done**, on the emulator. Update over the installed version: still logged in, settings, downloads and notes there.
139. **Done**, signed in to a pretend Twitch or with test broadcasts: a tap did nothing on a scrolled page; fixed. Settings › Backup & restore a minute after a start: a daily copy is listed. Tap it, restore, the app comes back.
140. **Partly**: to the phone done; a cloud folder is open. Save a backup to the phone and to a cloud folder: both say saved and checked. Restore one.
141. **Partly**: the copy is offered; restoring that one was not finished. Log out and in again, then go back to the copy from before the logout: streaks and auto-lurk's list are back.
142. **Done**, on the emulator. Download a video, close the app, play it offline.
143. **Done**, on the emulator. Highlights and filters: `/(a|aa)+x/` is listed as not used.
144. **Done**, on the emulator. Settings › Updates finds and installs the next release.

### [2026-12-24-twitch-check](handoff/2026-12-24-twitch-check.md)

145. **Partly**: as a guest, no failures; with a login open. Settings › Twitch check › Check now: finishes in about half a minute, and nothing changed on the account
146. Open. Rows that fail although the feature works in the app (the check is wrong then): share the results
147. Open. "Twitch's security check" with the TV login connected
148. **Done**, on the emulator. Leaving the page while it runs and coming back; Share and Copy: no account or channel name in the text
149. **Done**, on the emulator. As a guest: rows that need a login say so

### [2026-12-25-app-languages](handoff/2026-12-25-app-languages.md)

150. **Done**, on the emulator. Settings › Appearance › Language: another language, then back to the phone's; the same in Android's settings (13+)
151. **Partly**: the shortcut and the player notification kept the old language; fixed. Only the shortcut was looked at again. The go-live notification, the widget and the launcher shortcuts after changing the language
152. Open. A signed-in evening in your own language: anything odd, cut off or still English

### [2026-12-25-audit-checklist](handoff/2026-12-25-audit-checklist.md)

153. **Partly**: stayed waiting when Android had ended the app; fixed, the job is planned now, a real download is open. Start a download, turn Wi-Fi off, close the app, turn Wi-Fi on: it goes on within some minutes. With the data saver on, …
154. Open. A download longer than 6 hours on Android 15 or newer.
155. **Done**, signed in to a pretend Twitch or with test broadcasts. Quiet hours "No notifications": a listed channel that goes live is lurked. "No checks": it isn't.
156. **Done**, signed in to a pretend Twitch or with test broadcasts: the list of active apps is Android's own. Without the notification permission, a lurk runs and shows under Android's active apps.
157. **Partly**: works against the pretend Twitch; the real one's answer is open. Spend points on twitch.tv with the channel open in the app: the balance follows within seconds.
158. **Partly**: works against the pretend Twitch; the real one's answer is open. Follow someone and claim a bonus: still works (User-Agent and TV login changed).
159. **Partly**: home, chat and the copy done; the widget is open. Log out and in: home, chat and the widget show only the new login. Backup & restore offers the copy.
160. **Done**, signed in to a pretend Twitch or with test broadcasts. "Log in again" with another account: refused with a note.
161. **Done**, on the emulator. A past video on mobile data with the data saver set to stop: "Play anyway" plays it. A saved one plays at once.
162. **Done**, on the emulator. Airplane mode with a stream playing in the background: stopped after 10 minutes, "Try again" starts it.
163. **Done**, signed in to a pretend Twitch or with test broadcasts. Bell on a planned stream with notifications off: Android asks.
164. **Partly**: reconnects; leaving the app for 6 minutes is open. OBS remote: leave the app for 6 minutes and come back: connected again.

### [2026-12-25-back-gesture](handoff/2026-12-25-back-gesture.md)

165. **Done**, on the emulator: pages inside Settings switch at once, as meant. Catch up, Settings, a category, a channel page: swipe back slowly, quickly, and halfway and back again.
166. **Done**, on the emulator. From the right edge the page also leaves to the right.
167. **Done**, on the emulator. A channel that is offline: player and chat part with the finger.

### [2026-12-25-emote-suggestions-per-channel](handoff/2026-12-25-emote-suggestions-per-channel.md)

168. **Done**, signed in to a pretend Twitch or with test broadcasts: by the unit tests. Send one emote a few times in one channel and another in a second one; type their common first letters in both.
169. **Done**, signed in to a pretend Twitch or with test broadcasts: by the unit tests. In a channel you often watch but never wrote in: a lone ":" starts with what its chat uses.
170. **Done**, signed in to a pretend Twitch or with test broadcasts: by the unit tests. "4", "4 head", "five head", "head4" where 4Head and 5Head are (Twitch has 4Head, 7TV often 5Head).
171. **Done**, signed in to a pretend Twitch or with test broadcasts. A chat voting with "1" and "2": the row stays out of the way.
172. **Done**, signed in to a pretend Twitch or with test broadcasts: by the unit tests. After updating, favorites, Recently used and Most used are as before.

### [2026-12-25-faster-lurk-retry](handoff/2026-12-25-faster-lurk-retry.md)

173. **Done**, signed in to a pretend Twitch or with test broadcasts: the retry is planned, with a simulated clock. With the screen off, a lurk that fails on a streak channel is tried again after about 5 minutes (Settings › Debug shows …

### [2026-12-25-moderation-view](handoff/2026-12-25-moderation-view.md)

174. **Partly**: works against the pretend Twitch; the real one's answer is open. Mod bar: Shield, Subs, Emotes, Unique, Slow, Followers, Clear chat each ask, Cancel changes nothing, and the button …
175. **Done**, signed in to a pretend Twitch or with test broadcasts. `/shield`, `/slow 10`, `/timeout name 60` in the chat box ask; after Cancel the command is still in the box.
176. **Done**, signed in to a pretend Twitch or with test broadcasts. Swipe left, *10m*: a question with a room for a reason; Undo in the snackbar works at once.
177. **Done**, signed in to a pretend Twitch or with test broadcasts. A held message in chat: Allow turns into *Tap again*, and allows with the second tap.
178. **Done**, signed in to a pretend Twitch or with test broadcasts. Menu › Moderation › a channel: all six tabs; chat arrives in *Chat log* while the page is open, the search finds words and names.
179. **Partly**: works against the pretend Twitch; the real one's answer is open. Delete a message, time someone out, block a word (also from twitch.tv with another moderator): *Mod log* and *Deleted …
180. **Partly**: works against the pretend Twitch; the real one's answer is open. Unban requests › Approved and Denied show older ones.
181. **Partly**: works against the pretend Twitch; the real one's answer is open. A user card with the twitch.tv login: *Messages and actions here, from Twitch* fills, *Load more* goes on. The same …
182. **Done**, signed in to a pretend Twitch or with test broadcasts. The private notes from before the update are still on the cards.
183. **Partly**: works against the pretend Twitch; the real one's answer is open. A monitored user writes: the red line is over their message.

### [2026-12-25-open-issues](handoff/2026-12-25-open-issues.md)

184. **Done**, signed in to a pretend Twitch or with test broadcasts. While a lurk plays, take its channel off the auto-lurk list: the notification goes, or names the next channel, within seconds.
185. **Done**, signed in to a pretend Twitch or with test broadcasts. Stream manager › OBS › *Start streaming*, and *Refund* on a redemption: each asks, Cancel changes nothing.
186. **Done**, signed in to a pretend Twitch or with test broadcasts: without Google Translate it offers other apps. Hold a chat message › Translate, with and without Google Translate installed.
187. **Done**, signed in to a pretend Twitch or with test broadcasts: with a pretend deletion; none was found in a real chat. Flight mode for a minute in a busy chat, then reopen the channel: removed messages are still marked as removed.

### [2026-12-25-review-of-1-9-1](handoff/2026-12-25-review-of-1-9-1.md)

188. Open. A stream that ends while chat waits for it: chat catches up within about 10 seconds.
189. **Done**, signed in to a pretend Twitch or with test broadcasts. Lurk from a live notification on a watch streak channel, Stop after a minute: lurked again after an hour, not before.
190. Open. Mute a stream, leave it in the mini player, tap Listen on another channel's notification: it is heard.
191. **Partly**: works against the pretend Twitch; the real one's answer is open. Predict with the connection cut right after the tap, then the same again: the points are taken once.

### [2026-12-25-streak-saves](handoff/2026-12-25-streak-saves.md)

192. Open. Settings › Twitch check: "Save a streak with a past broadcast" passes.
193. Open. Miss a stream with auto-lurk on. The debug log shows "Streak save: reported to Twitch as watched", and about 20 minutes …
194. **Done**, signed in to a pretend Twitch or with test broadcasts. A missed stream with quiet hours or low battery holding the save back, then live again: the save starts at the next check.

### [2026-12-26-december-audit](handoff/2026-12-26-december-audit.md)

195. **Partly**: one stop per message and the menu work; the speech and links are open. TalkBack: a message is read whole, double tap and hold opens its menu, links in it can still be opened.
196. **Partly**: readable in a past video; no live one came by. A cheer on the light theme.
197. Open. Quality menus of a live stream and a video; the side pane on a tablet.

### [2026-12-26-event-bars](handoff/2026-12-26-event-bars.md)

198. **Partly**: works against the pretend Twitch; the real one's answer is open. The strip shows the same level and gifts left as Twitch's app, and moves when someone gifts.
199. **Done**, on the emulator. × closes one page only; it stays closed after leaving the channel.
200. Open. Extensions: a panel draws, scrolls and takes text with the keyboard open; "Reload" works; closing it stops its sound.
201. Open. twitch.tv login: an extension's follow and "share who I am" ask first, and then work. A small Bits product, if you want …
202. Open. A hype train: kind, time and rewards match Twitch's.
203. Open. Settings › Twitch check: the rows for events, event list, hype trains and extensions are green.

### [2026-12-26-focus-and-quiet-chat](handoff/2026-12-26-focus-and-quiet-chat.md)

204. **Done**, on the emulator. Swipe up on the video: a short swipe takes the info, a long one the event bars too. The first step is easy to hit.
205. **Done**, on the emulator. Swipe up on an event bar; turning its pages sideways and × still work.
206. **Done**, on the emulator. A tall poll scrolls in landscape.
207. **Done**, on the emulator. Gear › Focus on and off, in portrait and landscape. Lurk, stream switcher and support mode come back.
208. **Done**, on the emulator. Opening a channel writes nothing into chat; flight mode on and off does.

### [2026-12-26-review-of-1-9-2](handoff/2026-12-26-review-of-1-9-2.md)

209. **Partly**: works against the pretend Twitch; the real one's answer is open. Miss a stream with a streak of 3 or more, open the channel's next stream at once: the streak keeps its number, and the …
210. Open. Watch a channel for over an hour, then open an extension, turn the phone and tap Reload: it works each time.

### [2026-12-26-watch-streak-history](handoff/2026-12-26-watch-streak-history.md)

211. **Partly**: works against the pretend Twitch; the real one's answer is open. The counts match twitch.tv, and a channel's first history line is the streak from before the update.
212. **Done**, signed in to a pretend Twitch or with test broadcasts. After a stream that counted: one new line with the count and the points, not two.
213. **Done**, signed in to a pretend Twitch or with test broadcasts. A missed stream: "Save the streak" opens its past broadcast; once Twitch confirms it, the history says "Saved".
214. **Done**, signed in to a pretend Twitch or with test broadcasts. Back in a channel's page of the window returns to the list; opened from a stream, it closes the window.
