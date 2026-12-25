### Added
- Moderation: each channel's page now has its mod bar, *Deleted messages* with who removed them, a *Chat log* you can search,
  unban requests that were approved or denied, and the user card with a tap on any name. The same view opens over a channel's
  chat from the mod bar.
- The mod log is kept for 60 days, and has more in it: shield mode, AutoMod's holds and decisions, blocked terms, AutoMod settings, warnings
  read, unban requests, and possible ban evaders. Chips show only people, messages, AutoMod or the channel.
- User card for moderators: Twitch's own record of someone in the channel (all their messages, what AutoMod held, what moderators did and
  their comments; needs the twitch.tv login), and what the mod log says about them.
- Chat says over a message when its writer is monitored, restricted, a possible ban evader or banned in a channel that shares bans.
- Mod bar: *Clear chat*.

### Changed
- Everything risky in moderation asks first and says what it will do: shield mode, chat modes, lockdown, clearing chat,
  deleting, timeouts, unbans, unpinning, blocked terms, VIPs, moderators, suspicious users, and the same as chat commands. Allow and Deny on a held
  message take two taps.
- Moderators see in chat who changed a chat mode, cleared chat or started a raid.
- Moderators can always read deleted messages in chat, also with *Deleted messages* set to hidden.

### Developer
- moderation.db is at version 2: the new table `mod_log` and two indices (an automatic migration; notes stay).
- Twitch check has a row for the user logs.
