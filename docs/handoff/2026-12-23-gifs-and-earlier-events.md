# GIFs in chat, earlier events in the multi-view (Dec 23, 2026)

Asked: fix the two things the check of Twitch's events had left out.

- **GIFs.** EventSub sends a `gif` fragment with `gif {id, url}`, IRC a `gifs` tag (`0-33|<id>|<url>`, commas between
  several). Both become `Fragment.Gif`, drawn by `appendChatGif` (emotes/GifPreviews.kt) in a box 7 lines high, as Twitch
  doesn't say a GIF's shape. The address must be loaded unchanged (Twitch's rule), so there is no smaller version. The
  phone's chat log keeps it. A GIF that can't be loaded shows its title. Settings › Emotes › "Show GIFs in chat", on by
  default: the pictures come from GIPHY, as on Twitch, but the address is Twitch's, not a chatter's link.
- **Multi-view.** Each room's earlier subs, raids and announcements join the shared block at the top by time
  (`MultiHistory`); ones missed while the panel was hidden go among the live messages.
- "Load earlier messages" shows them as well when the page comes from the log service.

## Left as is

- The phone's own chat log stores messages only: with both services off, earlier subs show just the viewer's words.
- Past videos' chat replay: how it sends GIFs isn't documented, so they stay text there.

## To check on a phone (nothing here ran against Twitch or GIPHY)

1. A GIF in a sub's message: plays under the name, tall and wide ones whole, the list doesn't jump when it loads.
2. The same with "Show GIFs in chat" off, and in the multi-view.
3. Multi-view with two busy channels: cards among the earlier messages with their channel's mark, none twice; hide the
   chat for a minute and show it again.
