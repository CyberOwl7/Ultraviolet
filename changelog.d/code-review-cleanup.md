### Fixed
- **Drops:** turning *Farm drops* (or auto-lurk) off now ends a drops lurk at the next check, even with both lurk
  lists empty; before, it could keep playing in the background for up to an hour.
- **Multi-view chat:** moderators now see a channel's pinned message, and streamers their own polls and predictions,
  in the multi-view (they were left out there because the single-stream screen shows them elsewhere).
- **Updates:** tapping *Install again* no longer shows the new install as failed or cancelled.
- **Whispers, Drops:** switching accounts while Twitch's history or drops inventory was loading could show (and save)
  the previous account's data.
- **Load earlier messages:** a chat log service that sends a whole day at once no longer skips part of that day.
- **Drops:** times in the Drops window and box art use the app's usual format and size; whisper times follow the
  Settings › Date and time choice.

### Developer
- Drops reads its inventory and the campaign dashboard at once; a burst of claims ends in one inventory read.
- Removed copies: GQL response parsing (DropsGql uses ViewerGql's), drop note texts, chat log row decoding, box-art
  sizing (`sizedBoxArt`), the tips switch (uses `SwitchRow`); dropped unused fields (`EarlierChat.source`).
