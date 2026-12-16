# Multi-view chat: viewer card and live banners

- `MultiChatViewModel.openCard` mirrors `ChannelChatViewModel.openCard` (user, follow age via GQL for the message's
  channel, last live, phone log history, block list); `MultiUserCard` draws it with the everyone-actions. Moderator
  cards aren't offered in the multi-view (they need the channel's mod view models).
- Banners: one `LiveBannerState` per room (`followBanners`, same skip rules as `LiveBannersViewModel`), shown through
  the new `LiveBannerList` above the chat for the visible rooms, at most 180 dp tall (scrolls), hidden in the compact
  (typing) layout. Dismissals share `DismissedBanners` with the single stream.
- HANDOFF's "multi-view tiles lack banners, history, user card, clip cards, presence": chat history and clip cards
  were already there; banners and the card are now; Twitch presence stays single-stream (one page for one channel;
  points in tiles come from the minute-watched reports, PR #14).
- Untested on a device.
