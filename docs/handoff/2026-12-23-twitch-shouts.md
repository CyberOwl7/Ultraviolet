# Twitch Shouts (Dec 23, 2026)

Asked: Shouts for streamers and viewers, visible only to people who can use them (it is a beta).

Twitch's site calls them "creator messages": one message per viewer group and day, sent after a stream. There is no
public API; the requests and their fields were read from twitch.tv's own public scripts and sent as our own queries
(`core/twitch/.../gql/GqlShouts.kt`) with the twitch.tv web login, like whispers. Help page:
https://help.twitch.tv/s/article/streamer-shouts

- **Who sees it.** `creatorMessagesAvailable { hasReceived unreadCount isEligibleCreator }`. The home menu item shows
  with either flag, the Sent page, Write and the stream manager's card only with `isEligibleCreator`. No login, no
  answer or an error means hidden. Asked again every 30 minutes while the app is in use, and Hermes'
  `creator-messages-available.<user id>` tells of a first one at once.
- The site also has an experiment flag per channel, which the app doesn't read: a streamer could be eligible there and
  still see no button on twitch.tv.
- **Groups.** New Followers and New Subscribers need a clip, unless the channel has none. Regulars & More is public.
  500 characters, no links. Sending asks for a confirmation first.

## Left out

- Emotes typed in a Shout go out as words (received ones are drawn); polls in Shouts; public Shouts on channel pages;
  the dashboard's numbers beyond delivered and opened.

## To check on a phone (nothing here ran against Twitch)

1. An account without Shouts, and one without the twitch.tv login: no menu item, no card in the stream manager.
2. An account that has received one: menu item with the unread count, the list, a reaction, claiming points, deleting.
3. A new Shout while the app is open: a notification, and a tap on it opens the window.
4. A streamer in the beta: groups with their counts, a Shout with a clip, then that group is greyed out for the day.

If a request is refused, the message under the page and Settings › Debug say which one.
