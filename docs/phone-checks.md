# The 214 open checks, numbered in file order

## 2026-12-21-audit-playback

1. Ad break filled by a backup copy, then pause for more than 10 s, then play: the copy is still current, or the stream comes back at the break's end (`AdBlocker.playerIdle`, `startBackup`).
2. The same in a break that is cut (no backup): after the pause the search for a backup goes on.
3. On a backup copy with a flaky network (toggle airplane mode for 2 s): the copy keeps playing; with the main stream really gone (stream ended in the break) it still switches back (`AdBlocker.watchMainStream`).
4. Settings › Playback › catch-up speed at 1.01: a stream that falls behind catches up slowly and nothing reloads (`CatchUp.desiredSpeed`).
5. Multi-view, a tile on a backup copy: press Stop in the notification before the break ends. Nothing plays after the break; back in the app every tile starts at live (`MultiViewModel.switchTo`).
6. Multi-view with the data saver set to stop streams, on mobile data: add a tile, press Try again on one. Neither loads; on Wi-Fi all start.
7. Multi-view, another screen on top (a channel opened from a tile) while a tile's stream comes up again: back on the multi-view the tile plays (it is no longer loaded while covered).
8. Multi-view on screen, Stop pressed in the notification shade, then Try again on a failed tile: it now stays stopped like the others until the app is left and opened again (before, that one tile started alone).
9. Multi-view: remove two tiles in quick succession, add one and tap another's speaker at once: every change lands (`MultiStreams.edit`).
10. Multi-view, an ad break on a tile: its latency note after the break is where it was before it.

## 2026-12-21-audit-ui-settings

11. `AppNav.kt` `onNewIntent` listener (`handleDeepLink`): with a stream in the mini player and a few screens open, tap a go-live notification. The comment says the channel "opens on top of what's there"; Navigation's handling of an intent without `FLAG_ACTIVITY_NEW_TASK` may clear the back stack first. Check what back does afterwards and whether the mini player's stream survives.
12. `ChannelScreen.kt:153-163` with `ChannelViewModel.playbackStarted`: tap a stream card (the stream is fetched ahead on press), minimise at once. When the stream was ready before the channel lookup answered, the mini player and the media notification show the lowercase login without a picture or title, and nothing updates them later. If seen: in `load()` after the user is stored, call `nowPlaying.started(...)` again when `nowPlaying.channel.value?.login == login` (the chat view model's collector of `nowPlaying.channel` needs a `distinctUntilChanged()` first, see "Outside this area").
13. `ChannelViewModel.load`: switch the network off, open a channel from a stored card, switch it on again. The lookup gives up after three tries; when the stream then plays there is no Retry button on screen, so chat and badges stay missing until the screen is reopened.
14. `ChannelExtrasRow.kt` `ChannelExtrasViewModel.bind`: a failed "do I follow" read leaves no Follow button for the screen's life (no second try).
15. Wide layouts (side pane from 840 dp, two columns from 600 dp): read, nothing proven wrong; not seen on a tablet or a foldable.

## 2026-12-22-interface-tidy-up

16. Settings › Playback and Player: the groups, and the delay settings now under Playback.
17. Settings with a large font: chips wrap, long choices in the menu pills keep two lines.
18. Following: Offline and Activity rows, a missed streak with Save, long press on a row.
19. Channel screen as a guest and logged in, with many tags: name, tags, bell, Follow on one line.
20. A whisper conversation: back, delete with its question, the keyboard over the message box.
21. Landscape on a phone: full-screen video with chat; on a tablet still the start screen beside the channel.
22. Light theme: open and leave a channel; the clock is light over the player and dark again after.
23. Light theme: names in a busy chat; a past video's top.
24. Browse: scroll down, tap search, type fast; come back from a channel (the keyboard stays closed).
25. Following with streams in the multi-view: scroll down and up, the button folds and unfolds.
26. Player menu: open it and wait ten seconds; it stays, and the buttons go a few seconds after it is closed.
27. Drops window while it reads: the spinner takes the refresh button's place.

## 2026-12-22-newcomer-ui

28. Tab names with three and four tabs, at a large font size too (names give way: open tab only, then icons).
29. Following as a guest and with a login but no follows; the buttons.
30. Guest: Log in under chat and in multi-view, then the login itself.
31. Fresh install: names on the tab bar and no stats boxes from the first stream on.

## 2026-12-23-chat-after-mini-player

32. Minimize and tap the mini player at once, and again after a while: the same chat, no new "Joining chat…".
33. Mini player, then the same channel from Following: the same chat.
34. Settings › Chat › keep connected 5 min; leave the app for longer: "Reconnected to chat" and the missed messages.

## 2026-12-23-delete-own-messages

35. Own channel: swipe your own message left, Delete. It shows as deleted, with "Your message was deleted".
36. The same as a moderator in someone else's channel.
37. If it says "Couldn't delete", note the words after it: they say which of the two ways refused.

## 2026-12-23-faster-app

38. Following and Browse: pull to refresh while scrolling.
39. A channel with a large 7TV set, opened for the first time: emotes and badges in the first lines, cheers, zero-width emotes.
40. Typing `:` and a few letters in a large channel.
41. Open and leave channels quickly; chat of the last one connects.
42. Stop a stream, wait, start another: latency and stats show, and a stalled stream still recovers.
43. Settings › Data saver: today's use still counts up.

## 2026-12-23-interface-overhaul

44. Start screen: open it cold on a slow connection; placeholders pulse, then the streams fade in.
45. Following › Activity: days, reminders; Offline: "Last live …" lines.
46. Browse: category tiles, pinch to more or fewer columns.
47. Channel with the bonus ready and a streak, with large text: nothing above chat is cut off.
48. A tablet held upright: video on top at full width; turn it, and back.
49. A viewer's card: Mention, Reply, Whisper, Channel; as a moderator too.
50. Rewards: both chips, and the limit for redeeming without asking.
51. Whispers: a long conversation, a short one, the keyboard over the box.
52. Settings: search, each menu under Chat and Appearance, log in and out, connect the TV login.
53. Login: inside the app, in the browser (the code), as a guest; on its side the page scrolls.
54. 7TV gradient names on the light theme, with scrolling still smooth.
55. Moderation: pictures, a live channel, an error with Try again.

## 2026-12-23-recent-changes-review

56. Streak reminder › Lurk, with the app closed and open: the stream starts muted, as a lurk.
57. Subscribe up to the bank's check: it stays in the app.
58. Get Bits up to PayPal's page: it stays in the app.
59. Following › Activity in flight mode after the follows have loaded: an error with Try again.

## 2026-12-23-safer-moderation-gestures

60. Swipe right replies and swipe left opens the sheet, also with Android's gesture navigation (start a little in from the edge).
61. Delete, each timeout, Custom, Warn and Ban from the sheet and from the long-press menu.
62. Hold a message in a fast chat: the menu stays put, and chat catches up once it closes.
63. Time out two people, undo the first from the mod bar; one lifted by another moderator leaves the list.
64. Allow and Deny on a held message: the buttons go and chat says what was decided.

## 2026-12-23-security-check

65. Tap a live, a mention, a whisper, a drops and an update notification, with the app closed and open: the right screen.
66. Open a twitch.tv channel, clip and video link from another app, with the app closed and open.
67. Play, pause, mute, lurk and close from the notification, lock screen, headphones, and a watch or car if at hand.
68. Get Bits, Subscribe and Gift subs up to the payment page, with PayPal too: it stays in the app and names the site.
69. Settings › TV login › Connect: the approval page still opens in the app.
70. A bonus claimed by itself, and a follow (integrity check).
71. OBS remote connects. An own chat log service with http://, if there is one.
72. Save a backup and restore it.

## 2026-12-23-smarter-emote-suggestions

73. Type "kek", pick KEKWait, send; type "kek" again: KEKWait is first.
74. In a busy chat, type the first letters of what everyone is sending: it is near the front.
75. `:laugh`, `:kapap`, "feels good", a lone `:`.
76. `:kekw:` with the keyboard's own suggestions on: the emote takes its place and typing goes on normally after it.
77. After picking an emote the row stays with it first; tap it twice more.
78. The same in the multi-view's chat box.

## 2026-12-23-smoother-ad-breaks

79. Open a few big channels: they start without a wait, and in the same quality as before.
80. Sit through a mid-roll: no stop, no repeated or missing words, no pop; Latency in the info boxes stays about the same.
81. The controls during a break say "Ad break skipped" and from where.
82. A break that goes on from the recording: the picture jumps back about 20 s, plays, and is at live again soon after.
83. A break with nothing to play: one small line at the bottom edge, also in the mini player and a multi-view tile.
84. Watch streak, drops and channel points go on through a break as they do otherwise.
85. A subscribed channel still says "Ad-free: subscribed".
86. A past broadcast plays, seeks, and its chat replay is in step.

## 2026-12-23-smoother-transitions

87. Home: scroll up and down quickly; the bars follow without a hitch. Taps where a hidden bar was reach the list.
88. A stream with polls or a pin on top: open and close the keyboard. The info folds with it, the chat doesn't jump.
89. Type a few words with emote suggestions on, and an "@name"; tap one while it shows.
90. Reply to a message and cancel it, in a stream's chat and in the multi-view's.
91. Open a stream: one spinner until the picture. An ad break with the controls going and coming; picture-in-picture in one.
92. Multi-view with four streams: open and close the chat, all three layouts, "Make main", both orientations. No black flash.
93. A channel you moderate: a timeout shows once, in the mod log's words. One you don't: with its length.
94. Cold start: no spinner before Following.

## 2026-12-23-useful-gestures

95. Swipe a message right: the arrow colours and ticks when far enough. Scrolling a fast chat never starts a reply by accident.
96. With Android's gesture navigation, a swipe that starts a little in from the left edge replies instead of going back.
97. Pinch a busy chat: no stutter, and the newest line stays in sight.
98. Mini player: move it between corners quickly without closing it; push it out to the left and right; the small lurk pill too.
99. Landscape: swipe the chat in and out, also with the picture zoomed in (then one finger pans) and on the volume slider.
100. Hold a past video, then turn the phone while holding: the speed goes back to the one picked.

## 2026-12-24-chat-timing-and-moderation

101. In an ad break filled from the recording: the note "Chat waits … s for the video" appears, chat stops for about that long and goes on in step; after the break it catches up. *Show now* brings everything at once.
102. Playing normally, the note never shows. If it does with a stream that is only a little slow, the usual latency is set too low (`ChatDelay`).
103. Slow mode channel: send a message, the button counts down and Twitch accepts the next one at 0.
104. Empty box: the button lists what was sent, newest at the bottom; a tap puts it in the box.
105. Menu › Moderation › All queues with several channels: a held message shows up and Allow/Deny works.
106. User card › Suspicious… › Monitor: first "log in again", afterwards it works, and twitch.tv shows the mark.

## 2026-12-24-folder-backups

107. Choose a folder (a new one in Documents, say): a file appears in it and in the list.
108. The next day, after using the app: a second file. Also with the app closed.
109. Uninstall, install, choose the folder again: the old backup is listed. Tap it, restore, log in.
110. Delete or rename the folder, Back up now: it says the folder can't be reached.
111. A folder of a cloud app, if one is offered.

## 2026-12-24-following-catch-up-live-buttons

112. Following: sort by "Just started", pick a category, search, make a group, put the page under group headers. Restart: the order is kept, the filter is gone.
113. Catch up: clips play one after another, also in full screen; back in the list the played ones are marked.
114. A go-live notification: the picture, and each button with the app closed and the phone locked. Listen should start within a few seconds.
115. Lurk from a notification, then open the app; then Stop in the lurk's notification.
116. Multi-view from two notifications, then tap one: both streams are there.

## 2026-12-24-muted-video-sound

117. A past video with muted parts from a stream that ended a few hours ago (the seek bar on twitch.tv shows them in red): the parts have sound, and picture and sound stay in step at their edges.
118. One from two days ago: mostly silent there, with "Twitch muted this part" for a moment and along with the controls.
119. Seek into and out of such a part, and change the quality in one.
120. Save a video soon after the stream, turn the network off, play a muted part.
121. Settings › Playback › Past videos: switched off, muted parts are silent as before.
122. Block ads on, logged out and logged in: breaks are still skipped.

## 2026-12-24-player-and-multi-view

123. A quiet stream at 200 to 300%: louder, no crackling, also over Bluetooth. Mute and unmute from the player and the notification.
124. Set volume and quality on two channels, go back and forth, close the app: each keeps its own. Wi-Fi and mobile data apart.
125. Lurk and leave lurk on a channel with a boosted volume: the volume comes back.
126. Fullscreen: open the list, pick another stream. Fullscreen stays, and leaving it afterwards shows the bars again.
127. Let a stream end in fullscreen: the list opens.
128. Multi-view: save a group, empty the multi-view, open the group. Delete one and undo.
129. Two streams of the same event: line up, then − and + until they match. It holds for ten minutes and after an ad break.
130. The ⋮ menus of the multi-view and of a tile, in portrait and landscape.
131. Settings › Playback › Volume: the slider, the switch, and forgetting what was saved.

## 2026-12-24-predictions-polls-raids

132. A small prediction: the dialog, your points in the banner, the balance under the chat, the result.
133. Vote in a poll; a second vote for points where the streamer allows them.
134. Go now during a raid's countdown: Settings › Debug, tag `live`, says "Raid joined". Same with Follow raids on.
135. Give a few points to a community goal (rewards sheet › Goals).
136. After a resub: the banner, sharing it with and without the streak.
137. If Twitch refuses: tag `part` in Settings › Debug has its reason.

## 2026-12-24-safe-data

138. Update over the installed version: still logged in, settings, downloads and notes there.
139. Settings › Backup & restore a minute after a start: a daily copy is listed. Tap it, restore, the app comes back.
140. Save a backup to the phone and to a cloud folder: both say saved and checked. Restore one.
141. Log out and in again, then go back to the copy from before the logout: streaks and auto-lurk's list are back.
142. Download a video, close the app, play it offline.
143. Highlights and filters: `/(a|aa)+x/` is listed as not used.
144. Settings › Updates finds and installs the next release.

## 2026-12-24-twitch-check

145. Settings › Twitch check › Check now: finishes in about half a minute, and nothing changed on the account
146. Rows that fail although the feature works in the app (the check is wrong then): share the results
147. "Twitch's security check" with the TV login connected
148. Leaving the page while it runs and coming back; Share and Copy: no account or channel name in the text
149. As a guest: rows that need a login say so

## 2026-12-25-app-languages

150. Settings › Appearance › Language: another language, then back to the phone's; the same in Android's settings (13+)
151. The go-live notification, the widget and the launcher shortcuts after changing the language
152. A signed-in evening in your own language: anything odd, cut off or still English

## 2026-12-25-audit-checklist

153. Start a download, turn Wi-Fi off, close the app, turn Wi-Fi on: it goes on within some minutes. With the data saver on, it doesn't on mobile data.
154. A download longer than 6 hours on Android 15 or newer.
155. Quiet hours "No notifications": a listed channel that goes live is lurked. "No checks": it isn't.
156. Without the notification permission, a lurk runs and shows under Android's active apps.
157. Spend points on twitch.tv with the channel open in the app: the balance follows within seconds.
158. Follow someone and claim a bonus: still works (User-Agent and TV login changed).
159. Log out and in: home, chat and the widget show only the new login. Backup & restore offers the copy.
160. "Log in again" with another account: refused with a note.
161. A past video on mobile data with the data saver set to stop: "Play anyway" plays it. A saved one plays at once.
162. Airplane mode with a stream playing in the background: stopped after 10 minutes, "Try again" starts it.
163. Bell on a planned stream with notifications off: Android asks.
164. OBS remote: leave the app for 6 minutes and come back: connected again.

## 2026-12-25-back-gesture

165. Catch up, Settings, a category, a channel page: swipe back slowly, quickly, and halfway and back again.
166. From the right edge the page also leaves to the right.
167. A channel that is offline: player and chat part with the finger.

## 2026-12-25-emote-suggestions-per-channel

168. Send one emote a few times in one channel and another in a second one; type their common first letters in both.
169. In a channel you often watch but never wrote in: a lone ":" starts with what its chat uses.
170. "4", "4 head", "five head", "head4" where 4Head and 5Head are (Twitch has 4Head, 7TV often 5Head).
171. A chat voting with "1" and "2": the row stays out of the way.
172. After updating, favorites, Recently used and Most used are as before.

## 2026-12-25-faster-lurk-retry

173. With the screen off, a lurk that fails on a streak channel is tried again after about 5 minutes (Settings › Debug shows "trying that stream again in 5 min").

## 2026-12-25-moderation-view

174. Mod bar: Shield, Subs, Emotes, Unique, Slow, Followers, Clear chat each ask, Cancel changes nothing, and the button does what it says.
175. `/shield`, `/slow 10`, `/timeout name 60` in the chat box ask; after Cancel the command is still in the box.
176. Swipe left, *10m*: a question with a room for a reason; Undo in the snackbar works at once.
177. A held message in chat: Allow turns into *Tap again*, and allows with the second tap.
178. Menu › Moderation › a channel: all six tabs; chat arrives in *Chat log* while the page is open, the search finds words and names.
179. Delete a message, time someone out, block a word (also from twitch.tv with another moderator): *Mod log* and *Deleted messages* show it with the right name, and still do after the app was closed.
180. Unban requests › Approved and Denied show older ones.
181. A user card with the twitch.tv login: *Messages and actions here, from Twitch* fills, *Load more* goes on. The same without that login.
182. The private notes from before the update are still on the cards.
183. A monitored user writes: the red line is over their message.

## 2026-12-25-open-issues

184. While a lurk plays, take its channel off the auto-lurk list: the notification goes, or names the next channel, within seconds.
185. Stream manager › OBS › *Start streaming*, and *Refund* on a redemption: each asks, Cancel changes nothing.
186. Hold a chat message › Translate, with and without Google Translate installed.
187. Flight mode for a minute in a busy chat, then reopen the channel: removed messages are still marked as removed.

## 2026-12-25-review-of-1-9-1

188. A stream that ends while chat waits for it: chat catches up within about 10 seconds.
189. Lurk from a live notification on a watch streak channel, Stop after a minute: lurked again after an hour, not before.
190. Mute a stream, leave it in the mini player, tap Listen on another channel's notification: it is heard.
191. Predict with the connection cut right after the tap, then the same again: the points are taken once.

## 2026-12-25-streak-saves

192. Settings › Twitch check: "Save a streak with a past broadcast" passes.
193. Miss a stream with auto-lurk on. The debug log shows "Streak save: reported to Twitch as watched", and about 20 minutes after the save whether the streak is intact.
194. A missed stream with quiet hours or low battery holding the save back, then live again: the save starts at the next check.

## 2026-12-26-december-audit

195. TalkBack: a message is read whole, double tap and hold opens its menu, links in it can still be opened.
196. A cheer on the light theme.
197. Quality menus of a live stream and a video; the side pane on a tablet.

## 2026-12-26-event-bars

198. The strip shows the same level and gifts left as Twitch's app, and moves when someone gifts.
199. × closes one page only; it stays closed after leaving the channel.
200. Extensions: a panel draws, scrolls and takes text with the keyboard open; "Reload" works; closing it stops its sound.
201. twitch.tv login: an extension's follow and "share who I am" ask first, and then work. A small Bits product, if you want to try one.
202. A hype train: kind, time and rewards match Twitch's.
203. Settings › Twitch check: the rows for events, event list, hype trains and extensions are green.

## 2026-12-26-focus-and-quiet-chat

204. Swipe up on the video: a short swipe takes the info, a long one the event bars too. The first step is easy to hit.
205. Swipe up on an event bar; turning its pages sideways and × still work.
206. A tall poll scrolls in landscape.
207. Gear › Focus on and off, in portrait and landscape. Lurk, stream switcher and support mode come back.
208. Opening a channel writes nothing into chat; flight mode on and off does.

## 2026-12-26-review-of-1-9-2

209. Miss a stream with a streak of 3 or more, open the channel's next stream at once: the streak keeps its number, and the debug log shows the save of the missed one.
210. Watch a channel for over an hour, then open an extension, turn the phone and tap Reload: it works each time.

## 2026-12-26-watch-streak-history

211. The counts match twitch.tv, and a channel's first history line is the streak from before the update.
212. After a stream that counted: one new line with the count and the points, not two.
213. A missed stream: "Save the streak" opens its past broadcast; once Twitch confirms it, the history says "Saved".
214. Back in a channel's page of the window returns to the list; opened from a stream, it closes the window.
