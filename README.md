<p align="center"><img src="docs/logo.png" alt="Ultraviolet logo" width="128"></p>

# Ultraviolet

**An all-purpose, power-user Twitch app for Android.**

Ultraviolet is a native Android app for watching Twitch, chatting, keeping your watch streaks and channel points
ticking over, and moderating or running your own channel, all from your phone. It aims to do what the official app
does, and a lot of what it doesn't: low-latency playback with optional ad blocking, multi-view, 7TV / BetterTTV /
FrankerFaceZ emotes, Bits, subs and drops, a full moderation toolkit, background auto-lurk, offline downloads and
much more.

- Android 8.0 or newer
- Free, no tracking, no Google Play Services needed
- Installed and kept up to date from GitHub Releases (in-app updates or [Obtainium](https://github.com/ImranR98/Obtainium))

> Ultraviolet is a hobby project, made for the greater good. It is not an official Twitch app, and it is not endorsed by or
> affiliated with Twitch in any way. Purely for transparency: its developer is a Twitch Partner, but Twitch has no part in this app.

---

## Highlights

| | |
|---|---|
| 🎬 **Watch your way** | Native player with low latency (about 1–1.5 s behind the streamer), quality per Wi-Fi / mobile data, audio-only, picture-in-picture, a mini player, background audio and a sleep timer. |
| 🧱 **Multi-view** | Up to four streams at once in a grid, each with its own player and chat, hear one or several, even one per ear. |
| 🚫 **Optional ad blocking** | Takes Twitch's stitched-in ads out of the stream, with a per-channel *Support mode* for streamers you want to support. |
| 💬 **Power chat** | 7TV, BTTV and FFZ emotes (including personal emotes, paints and badges), user cards, highlights and filters, chat search, replies, whispers and chat history. |
| 🔥 **Streaks & points** | Watch streak tracking and reminders, automatic bonus claiming, reward redemption and background auto-lurk so you never miss a streak. |
| 💎 **Bits, subs & drops** | Cheer with Bits, Gigantify an emote, subscribe or gift subs, and follow and auto-claim Twitch drops, even farming them in the background. |
| 🛡️ **Moderation** | Swipe a message for one-tap delete, timeout or ban, ban waves, AutoMod queue, mod log, raid and bot-flood detection with one-tap lockdown. |
| 🎛️ **Run your channel** | A stream manager for your own channel and an OBS remote with studio mode, sources, replay buffer and audio from your phone. |

---

## Screenshots

<p align="center"><img src="docs/screenshots/multiview.webp" width="720" alt="Multi-view with four live streams"><br><sub>Multi-view: four live streams at once, each with its own latency</sub></p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/player-chat.webp" width="240" alt="Live stream with chat and 7TV emotes"><br><sub>Live stream with chat and 7TV emotes</sub></td>
    <td align="center"><img src="docs/screenshots/stream-info.webp" width="240" alt="Latency, buffer and quality stats"><br><sub>Latency, buffer and quality stats</sub></td>
    <td align="center"><img src="docs/screenshots/mini-player.webp" width="240" alt="Mini player over the app"><br><sub>Mini player over the app</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/browse.webp" width="240" alt="Browse top live streams"><br><sub>Browse top live streams</sub></td>
    <td align="center"><img src="docs/screenshots/following.webp" width="240" alt="Following, saved on the phone"><br><sub>Following, saved on the phone</sub></td>
    <td align="center"><img src="docs/screenshots/channel-page.webp" width="240" alt="Channel page"><br><sub>Channel page</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/user-card.webp" width="240" alt="User card"><br><sub>User card</sub></td>
    <td align="center"><img src="docs/screenshots/settings.webp" width="240" alt="Settings"><br><sub>Settings</sub></td>
  </tr>
</table>

---

## Features

### Watching

- **Native player** (Media3 / ExoPlayer) with quality choice, audio-only mode, picture-in-picture in the video's own
  aspect ratio, background audio with lock-screen controls, a volume slider, and fit / fill / stretch with
  pinch-to-zoom.
- **Switch streams inside the player:** a list of who's live, also in fullscreen and when a stream ends.
- **Volume and quality remembered for each channel**, with a volume of up to 300% for quiet streamers.
- **Low latency and catching up:** follows Twitch's low-latency mode, adapts to your connection, and speeds up
  slightly when it falls behind instead of reloading. Info boxes show latency, buffer, speed and quality, and say
  where stutter most likely comes from.
- **Mini player:** pull the video down and the stream keeps playing over the rest of the app; push it off the side to close it.
- **Lurk mode:** muted, lowest quality, video folded away so chat gets the room.
- **Default quality for Wi-Fi and mobile data**, plus a data saver for metered connections.
- **Bad connections:** the stream plays on from its buffer, reconnects by itself and jumps back to live.
- **Configurable gestures** on the video (tap, double tap, triple tap, swipes), and **clips** made, copied and shared
  straight from the player.
- **Rewind** a live stream (1, 5, 15 or 30 minutes back, or from the start), and **Night mode** sound that tames loud
  moments and lifts quiet speech.
- **Videos and clips:** past broadcasts, highlights, uploads and clips play in the app, with **chat replay** beside
  them and a **Continue watching** row for videos you didn't finish. Parts that Twitch muted play **with their sound** while
  Twitch still has it, usually for about a day.
- **Offline downloads:** save a past broadcast or video (360p to 1080p) and watch it without a connection.
- **Save clips to the phone** as video files, to keep or share outside Twitch.

### Multi-view

- Up to **four streams** at once: grid, one large with the others beside it, or stacked. Hold a tile to rearrange.
- Hear one stream, several, or put a stream in **one ear**.
- **Save groups** of streams and open them again, and **line up** streams that show the same event.
- A combined chat (each message tinted with its stream's colour) or one chat at a time, with a box that writes to
  any of them, the **emote picker and suggestions** of the channel you write to, and viewer cards.
- Each channel's polls, predictions, hype trains, event bars and pinned message show above the chat, and you can vote and
  predict there. Swipe them up to fold them away.
- When one of the channels raids, a banner lets you go along or stay, and **Focus** hides everything but video and chat.
- Watched minutes count for up to two tiles, so drops, streaks and points keep moving while you watch in multi-view.
- Ads are blocked per tile, and multi-view keeps playing in the background with the screen off.

### Ad blocking (optional)

- **Settings › Block ads** takes Twitch's stitched-in ads out of the stream. An ad break plays on from an ad-free copy of
  the stream, or from its recording about 20 seconds behind live. Only with neither does the player wait.
- **Support mode:** tap the heart on a channel's player to let its ads play as usual.
- **Ad-free with your account:** logging in is enough: channels you're subscribed to (or all, with Turbo) play
  without ads, also in multi-view, with no ad blocker needed.
- **Scripts:** uBlock Origin–style rules for Twitch's pages inside the app.

### Chat

- Live chat with badges, animated Twitch emotes, cheers, replies, mentions highlighted, and subs, gifts, raids,
  shoutouts, announcements and watch streaks as cards.
- **Take part:** put channel points on predictions, vote in polls, give to community goals and share your resub. The app
  always asks before it spends points.
- **7TV, BetterTTV and FrankerFaceZ** emotes (animated, wide and zero-width), live 7TV updates, **personal emotes**
  (7TV and BTTV Pro), and **7TV name paints and badges**.
- **Emote picker** with Favorites, Recently used, Most used and per-channel groups, search, and suggestions while
  typing. Tap any emote for its details.
- **User cards:** account and follow age, last live, gifted subs, their recent messages, and actions (mention,
  reply, whisper, block, report).
- **Chat history:** a channel opens with up to 800 messages of its recent chat, from the phone's own log (kept 30
  days by default) and from recent-messages; *Load earlier messages* goes further back, then on to a public chat log
  service such as logs.ivr.fi.
- **Highlights and filters** with your own words or chatters, **chat search**, `/me`, @-mention suggestions, chat
  text size, message times and many look-and-feel options.
- **Live events for every viewer:** polls, predictions, hype trains, pinned messages and raid banners over chat,
  channel point redemptions in chat, and a live viewer count.
- **Event bars:** Twitch's gift sub levels, goals, leaderboards and sponsors over the chat, with new events arriving without an
  app update, and the channel's **Twitch extensions** in the app. Swipe them away when you don't want them.
- **Focus:** one tap in the player's menu leaves only the video, the chat and what they need.
- **Translate:** hold a message and its translation shows under it, made on the phone. Over 50 languages.
- **Shared Chat**, **clip previews**, **GIFs and previews of links to them**, **whispers** (with your earlier ones from twitch.tv), and **mention alerts** while you're away.
- **Chat identity:** pick your global badge, channel badge and name colour.

### Watch streaks, channel points and auto-lurk

- **Channel points:** live balance, optional **auto-claim** of the bonus chest, and a **rewards sheet** to redeem
  rewards and power-ups from the app. Star your favorite rewards per channel and show only those.
- **Watch streaks:** your streak count, "kept / not confirmed / at risk" on the Following page, reminders, and help
  saving a **missed streak** by watching the past broadcast (or a clip) in time.
- **Progress and history:** one window with every streak, your longest ones, and when each grew, was missed, saved or ended.
- **Auto-lurk:** hold a channel on the Following page to let the app watch it in the background (muted, lowest quality) so streaks and points
  keep counting, with a Quick Settings tile and home-screen controls. A **priority in percent** per channel says who gets more of the time.
- **Twitch presence (opt-in):** let Twitch's own page run hidden alongside the app's player, so Twitch sees you
  watching.

### Bits, subs and drops

With your login (logging in inside the app covers these too):

- **Bits & subs:** the diamond next to your points balance shows your Bits and lets you **cheer** with a message
  (after a confirmation). **Get Bits**, **Subscribe** and **Gift subs** open Twitch's own checkout in the app, signed
  in for that page only, so the app never sees your payment details.
- **Gigantify an emote** from the power-ups tab, right in the app.
- **Floating Rewards and Bits & subs buttons** over the chat that keep clear of the newest messages; long-press one
  to keep them in the bar above chat instead.
- **Drops:** a Drops window with every campaign in progress, a progress bar per drop, **Claim** / **Claim all**,
  rewards received and recent events. Progress moves live while you watch, earned drops are claimed by themselves,
  and a bar pops up on the player for a moment as the drop the stream is earning moves on. A reminder tells you when a campaign's game
  account isn't linked yet.
- **Farm drops with auto-lurk:** the app lurks a live channel that earns a campaign you've started, and swaps it for
  another if it doesn't. Watch streaks still come first.

### Browsing and the home screen

- **Following**, **Browse** and **Moderation** pages: live channels first, recommendations, top categories and
  streams, search, and tag search.
- **Following in your order:** sort and filter it, and put channels into **groups** of your own.
- **Catch up:** the best clips of your channels since you last watched them, played one after another.
- **Saved channels** on the phone, with or without a Twitch login, and **mute** to hide a streamer everywhere.
- **Channel pages** in the app: banner, bio, schedule, videos and clips, follow and the go-live bell.
- **Go-live notifications** without a push server or Play Services, plus **category and title alerts** (e.g.
  "drops", "subathon"), quiet hours and per-channel mute. Get them for **favorites only** (with their own sound),
  hold them back for categories you don't care about, and don't repeat a channel that restarts its stream. **Lurk**,
  **Listen** and **Multi-view** buttons work right from the notification.
- A **"Live now" home-screen widget** and **launcher shortcuts** for the channels you watched last.
- Twitch links open in the app.

### Moderation

In channels you moderate (or your own):

- Swipe a message left (or long-press it) to delete it, warn, ban or time out its sender; swiping right replies, as in
  every chat. Your own messages can be deleted too. The long-press menu also pins messages and has **"Ban everyone who sent this"** for bot waves.
- **Undo** for each of your recent timeouts and bans, and **Allow** and **Deny** on held messages right in chat.
- A **mod bar** for slow mode, followers-only, subscribers-only, emote-only, unique chat and shield mode, with
  **raid and bot-flood warnings** and a one-tap lockdown.
- Moderator commands (`/ban`, `/timeout`, `/slow`, …), blocked terms and the ban list, VIPs and moderators
  (`/vip`, `/mod`, `/raid` in your own channel), and private notes on user cards.
- A **Moderation screen** with the AutoMod queue, unban requests, mod log and suspicious users per channel.

### Running your own channel

- **Stream manager:** live state, viewers, ads (snooze or run), markers, clips, stream info with presets, polls,
  predictions, rewards and redemptions, raids and an activity feed.
- **OBS remote** (OBS 28 or newer) over OBS's built-in WebSocket server: start and stop streaming and recording,
  switch scenes (with **studio mode** and your choice of transition), show and hide sources, save replays from the
  replay buffer and set each audio input's volume.

### Make it yours

- **In your language:** Brazilian Portuguese, Chinese (simplified and traditional), English, French, German, Italian, Japanese,
  Korean, Polish, Russian, Spanish, Swedish, Turkish and Ukrainian. It follows the phone, or pick one in Settings ›
  Appearance. Found a sentence that sounds wrong? Corrections are welcome.
- Light, dark or system theme, wallpaper colours, **pure black** for OLED screens, fonts, text and screen size.
- A Settings search, **backup and restore** of settings, lists, moderation notes and watch stats (with daily copies
  on the phone to go back to, and daily backups to a folder you choose), and a debug report you can share (secrets removed).
- A short **intro** on first start and **tips** at the end of the Following and Browse lists (both can be turned
  off or shown again in Settings › Appearance).
- **Several accounts:** switch between them without logging out; each keeps its own streaks, stats and whispers.
- **Continue without login:** watch, read chat and browse without a Twitch account.

The full, detailed description of every feature (and how it works under the hood) is in
[docs/FEATURES.md](docs/FEATURES.md). What changed in each version is in
[CHANGELOG.md](CHANGELOG.md), and in the app under *Settings › Changelog*.

---

## Install

1. Download the latest APK from [Releases](https://github.com/CyberOwl7/Ultraviolet/releases) and install it
   (allow installing from your browser or file manager if Android asks).
2. Open the app and **Log in with Twitch**, or **Continue without login**.

**Updates:** the app looks for new releases by itself and shows a small *Update* chip at the top right; tap it for
the release notes and install with one more tap (*Settings › Updates*). You can
also add `https://github.com/CyberOwl7/Ultraviolet` to [Obtainium](https://github.com/ImranR98/Obtainium) (turn on
*Include prereleases* for beta builds).

## Privacy

- Your Twitch login is stored encrypted with a key from the Android Keystore and only ever sent to Twitch.
- No analytics, no ads SDKs, no Firebase or Google Play Services.
- Chat logs, notes, favourites and settings stay on the phone. Third-party services (7TV, BTTV, FFZ,
  GIPHY for GIFs in chat, recent-messages, the chat log service) are only asked for what they serve, and each can be
  turned off in Settings.
- Chat messages are translated on the phone; only the language files are downloaded, from Mozilla.

## Good to know

- Twitch has no official API for third-party players, chat extras, follows or channel points for viewers. Ultraviolet
  uses the same routes as Twitch's own website, so some features can stop working when Twitch changes things.
  [docs/FEATURES.md](docs/FEATURES.md) explains which features depend on what.
- Background auto-lurk needs notifications and the app excluded from battery optimisation (it asks), and a lurked stream uses about
  100–250 MB an hour.

## Building from source

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for the Twitch Client ID, build scripts, signing and releases.
In short: `./gradlew :app:assembleDebug` with JDK 17+ and the Android SDK.

## Feedback

Requests or issues? Open an [issue](https://github.com/CyberOwl7/Ultraviolet/issues), or visit the community and
developer on Twitch or Discord (links in the app's Settings).

## Support

Like Ultraviolet? Come say hi or support the developer on Twitch: [twitch.tv/shorkseven](https://www.twitch.tv/shorkseven).

## AI disclosure

AI was used in creating this app.

## License

Ultraviolet is free software under the [GNU General Public License v3.0](LICENSE). You may use, share and change it;
if you share a changed version, it must stay under the same licence with its source available.
