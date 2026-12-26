# Raid banner everywhere; event bars and Focus in multi-view

The raid banner now shows on every surface a stream plays on, and the multi-view has the event strip, folding and Focus.

## How it works
- `ui/live/StreamLiveUi.kt`: one `RaidBanner` for the channel page and the multi-view; `RaidOverVideo` (landscape without
  chat), `RaidInPip` (a line), `MiniRaid` (what the mini window needs from the kept channel's view model).
- `ui/player/MiniPlayer.kt`: a 48 dp row on top of the window. It opens after the window is in place, so that the shrink
  animation lands where it did before.
- `ui/multi/TileRaids.kt`: hears each tile's raids, shows the banner, counts the viewer in ahead, follows when the raid goes. A
  raid dismissed on any screen isn't followed on another (`DismissedBanners`).
- `ui/events/EventsRoom.kt`: one channel's event bars, formerly the body of `EventsViewModel`. The multi-view holds one per
  channel; `sharedStrip` merges their pages by rank.
- `ui/multi/MultiChatPanel.kt`: strip and live banners are in one `Foldable`.

## Choices
- Picture-in-picture shows text only: a button there would take the place of play/pause.
- Focus is one setting for the player and the multi-view. In focus, tile headers come and go with the controls, and viewer
  counts, latency and event bars are hidden. The raid banner stays.
- Event bars in the multi-view show only while its chat is open.
- No new texts, so nothing to translate.

## Checked
Unit tests (`TileRaidsTest`, `EventItemsTest`), and the real screens drawn off the phone with made-up data, with simulated taps and
swipes. Not tried: a phone, a login, a real raid, real picture-in-picture.

## To check on a phone
1. Raid while in multi-view: banner, Go now, ×, and letting the countdown run out.
2. The same on the mini player: does the row open smoothly, and does dragging, hiding and closing still work?
3. Picture-in-picture: is the line readable at the smallest size, and does a tap lead to the banner?
4. Landscape with the chat hidden: banner under the controls, nothing jumps.
5. Multi-view with two channels that have event bars: names and colours, tap opens the right channel, swipe up and down.
6. Focus in multi-view: controls and tile headers return with a tap, long press on a tile still opens its menu.
