# Animated cheers in chat (Cheers, HelixClient.getCheermotes, ChatText.appendCheer)

- Request: show "Cheer100", "Uni100", ... as Twitch does: the animated tier image, then the amount in the tier's
  colour. Xtra (AGPL-3.0, uploaded for reference) does it from GQL `cheerConfig`; nothing copied from it: written
  from Twitch's own Helix `bits/cheermotes` (global + the broadcaster's "channel_custom" ones, tiers with min_bits,
  colour, images dark/light × animated/static × scales 1..4).
- Loading: ChannelDirectory.cheermotes (SharedLookup per channel ID, like channel badges) from ChannelViewModel.start
  next to loadBadges; into Cheers (app-wide: globals by prefix, per-channel customs). Guest mode: none (Helix needs a
  login), so cheers stay text there. Shared Chat: a source channel's custom cheers aren't loaded (globals work).
- Drawing (appendFragments): Fragment.Cheermote (EventSub marks cheers) -> appendCheer: inline image (emote size,
  emoteScale for the URL scale, animated GIF via Coil like other emotes) + the bits in the tier colour, bold. The
  image's alternate text is the prefix, so copied text stays "Cheer100". Unknown cheer/tier: the old bold text.
  Anonymous chat (no cheer fragments): text of messages with Bits is matched word by word ("<letters><digits>"
  against known prefixes).
- Redraw: Cheers.version (Compose state) is in the remember keys of chatLineText, event cards' buildMessageText and
  CardHistory, so lines built before the list arrived redraw.
- Tests: CheermoteTest (Helix JSON, tier choice, image pick). Not run here; nothing compiled (no Android SDK).
- Untested on a phone: tier colours on the light theme (Twitch's colours as given), GIF animation speed/size.
