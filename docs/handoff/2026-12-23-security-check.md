# Security check of the whole app

Read for this: logins and token storage, everything another app can reach, web views, links, the network code, chat
rendering, downloads, updates, backups, logs, the workflows and the scripts. Tests ran on a desktop JVM; nothing ran on a phone.

## Fixed
- **Intents** (`ui/common/IncomingIntent`): Navigation reads its own extras from the activity's intent, and those can name
  any screen with any arguments. `MainActivity` builds each intent anew, and only a plain channel link reaches Navigation.
  A new extra for `MainActivity` has to be added to `IncomingIntent.clean`, or it is dropped.
- **Media session** (`PlaybackService.onConnect`): apps Android doesn't trust with media control are refused. Trusted ones
  get no command that changes what plays or where it shows (`OTHER_APPS_COMMANDS`).
- **Stream address:** Media3 shows an item's request metadata to every controller, and the address in it holds the playback
  token. `onAddMediaItems` drops it, so a controller's copy of an item has no address (`MediaItem.streamUrl` works on the
  player itself only).
- **IRC** (`IrcNames`): channel names and reply IDs go into commands unquoted. Both are checked before anything is sent;
  reply IDs can come from a chat log service.
- **Signed-in pages** (`ChannelPageLinks.target`): during a checkout any https page used to stay in the view, so also a
  link posted in the chat next to it. Now twitch.tv, the listed payment providers and whatever the checkout leads to
  stay; the rest goes to the browser. `SitePageNote` names a site that isn't Twitch. No user scripts on payment and
  activation pages. Hidden pages can't leave twitch.tv.
- **Encryption:** the shared HTTP client is TLS only, redirects included. `ObsClient` and `ChatLogArchive` (http:// address
  entered by the user) allow plain connections for themselves. Clip files must be https.
- **Smaller:** `noLocalAccess()` on every web view, only web links open from chat and profiles, limits for a restored backup,
  IPv6 addresses hidden in logs, `toString` without secrets for tokens, device codes and the OBS password.
- **Build:** actions pinned to commits, tests in a step without the signing key, no write token left in the checkout,
  `distributionSha256Sum` for Gradle. A Gradle update has to change that checksum as well (`gradlew wrapper
  --gradle-distribution-sha256-sum=…`).

## Looked at and fine
Token storage and refresh, login web views and cookie wipes, the hosts that get a token, receivers, `PendingIntent`s, the
file provider, database queries, GraphQL variables, the highlight and filter patterns, emote file names, downloads.
No key or token is in the files or the history. OkHttp 5.5.1 has a known flaw in certificate pinning (CVE-2026-129482);
the app doesn't pin certificates.

## Left as is
- An update without a checksum from GitHub is installed unchecked by the app. Android still refuses an APK that isn't
  signed with the same key.
- Payment providers are a fixed list. One that is missing opens in the browser when it is reached from the chat page
  (Get Bits); from `twitch.tv/subs/…` any provider stays in the view.
- The scripts a user adds in Settings run on signed-in Twitch pages. That is their purpose, and Settings says so.

## To check on a phone
- [ ] Tap a live, a mention, a whisper, a drops and an update notification, with the app closed and open: the right screen.
- [ ] Open a twitch.tv channel, clip and video link from another app, with the app closed and open.
- [ ] Play, pause, mute, lurk and close from the notification, lock screen, headphones, and a watch or car if at hand.
- [ ] Get Bits, Subscribe and Gift subs up to the payment page, with PayPal too: it stays in the app and names the site.
- [ ] Settings › TV login › Connect: the approval page still opens in the app.
- [ ] A bonus claimed by itself, and a follow (integrity check).
- [ ] OBS remote connects. An own chat log service with http://, if there is one.
- [ ] Save a backup and restore it.
