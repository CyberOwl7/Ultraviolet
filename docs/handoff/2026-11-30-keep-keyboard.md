# Settings › Chat: keep keyboard open after sending (ChatDisplayPrefs.keepKeyboardAfterSend)

- User's request: a switch for what the chat box does after sending. On (default) = as before, the keyboard stays
  open for the next message; off = it closes (focusManager.clearFocus(), as Back and a tap outside do).
- Where: ChatDisplaySettings key keep_keyboard_after_send; switch under "Stack redemptions" in ChatDisplaySection,
  in the settings search index. Read by ChannelViewModel / MultiChatViewModel (keepKeyboardAfterSend StateFlow), used
  in ChatInput and MultiChatInput.
- Closes only after the message went out (vm.send true); a failed send keeps the keyboard and the text.
- Untested: not compiled here (no Android SDK).
