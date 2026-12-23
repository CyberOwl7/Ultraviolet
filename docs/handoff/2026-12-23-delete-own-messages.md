# Deleting one's own chat messages

Where the user streams or moderates, their own messages have Delete, by the left swipe and in the long-press menu
(`ChatModHooks.isMine`, `MessageActions`). Not run on a device or against Twitch.

- **Viewers can't**: Twitch Support announced it in February 2026 for streamers and mods only
  (https://x.com/TwitchSupport/status/2021693856064930183), and the official API asks for a moderator.
- **Two ways** (`ModActions.deleteOwnMessage`): the official API first. Its documentation still refuses the broadcaster's and
  "another moderator's" messages, so when it does, the website's own request follows (`ViewerGql.deleteMessage`, needs the
  twitch.tv login). That request's shape is from memory of open-source clients, not confirmed against Twitch.
- Shared Chat: a message the user wrote in another channel of the session has Delete too; Twitch decides.

## To check on a phone
- [ ] Own channel: swipe your own message left, Delete. It shows as deleted, with "Your message was deleted".
- [ ] The same as a moderator in someone else's channel.
- [ ] If it says "Couldn't delete", note the words after it: they say which of the two ways refused.
