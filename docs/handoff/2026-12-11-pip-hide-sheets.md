# No sheets or dialogs over the PiP window

- Bottom sheets and dialogs are windows of their own, so one open when PiP started was drawn into the PiP window
  (the rewards sheet, in the user's screenshot). ChannelScreen composes ChannelModDialogs, ChannelChatDialogs
  (user card, badges, rewards) and EmoteInfoHost only when !inPip; PlayerBox its ClipDialog likewise. Their state
  is in the view models, so what was open shows again after PiP. Chat-pane sheets (chat identity) aren't composed
  in PiP anyway (the PiP layout is the player alone).
- Untested on a device (not compiled here).
