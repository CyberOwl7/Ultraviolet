### Fixed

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
