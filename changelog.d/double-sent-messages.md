### Added
- **A question before the same message goes out twice:** sending the message you just sent to the same chat again within 30 seconds asks
  *Send the same message again?* first. In chat, multi-view and whispers, also for `/me` and announcements. The same reply to somebody
  else goes out without a question.

### Fixed
- One tap could post a message twice when the connection broke off before Twitch answered: the app's network layer quietly sent it again.
  Chat messages, announcements and whispers are now sent only once. If it is unclear whether one arrived, the app says so before it is sent again.
