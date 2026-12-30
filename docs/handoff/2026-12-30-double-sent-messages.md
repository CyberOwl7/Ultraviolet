# Messages sent twice

A user's message went out twice at once. Two things could do that:

- **One tap, two posts.** OkHttp sends a POST again by itself when a connection breaks off before the answer and the host has another
  address. Shown in `HelixClientTest`. Chat messages, announcements and whispers now use a one-shot body (`HelixClient.once`), which rules that out.
- **Two sends.** A tap or key too many, a keyboard that puts the text back into the box, a rotation while sending, or a second try after an
  error although the first one arrived. `chat/SendGuard.kt` asks first.

Which of the two the user ran into isn't known.

## Choices
- Asked when the text is the same as the last message to that chat or person, for 30 s (as long as Twitch minds identical messages). Later
  repeats, and a message with another one in between, go out at once. Asked every time, also for emotes.
- The same reply to another message goes out without a question.
- After "no" the text stays in the box.
- Cheers carry a transaction ID and shouts close after sending; they are as before.
- New texts are English only, as usual.

## To check on a phone
- [ ] Send a message, type the same again and send: the question comes; Cancel sends nothing, *Send again* sends it.
- [ ] The same in multi-view and in a whisper.
- [ ] A second later in another channel, the same message goes out without a question.
