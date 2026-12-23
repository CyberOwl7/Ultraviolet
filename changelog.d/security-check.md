### Changed

- Get Bits, Subscribe and Gift subs: a payment provider's page, such as PayPal's, now has a line above it that names the
  site. Links in Twitch's chat on such a page open in the browser, and user scripts don't run there.
- Other apps can no longer change what plays, or show the video themselves; play, pause, seeking and mute from the
  notification, the lock screen, headphones and watches work as before.
- The app's own connections are always encrypted. The exceptions are the ones that can't be: OBS on your network, and a
  chat log service you entered with http://.

### Fixed

- Security: another app on the phone could open any screen of Ultraviolet with its own data in it, Twitch's page for
  approving a login included. From outside, only links to channels, clips and videos open now.
- Security: other media apps could read the address of the stream you watch, which holds your viewing token.
- Security: a reply to a message from a chat log service could have sent chat commands of that service's choosing in
  your name when written as `/me`.
- Logs you share leave out IPv6 addresses too, not only IPv4.
- A manipulated settings backup can no longer fill the phone's memory or storage while it is restored.

### Developer

- Workflows pin their actions to a commit, run the tests before the release key is in reach, and leave the repository's
  write token out of the checkout. The Gradle download is checked against its published checksum.
