# Saving clips to the phone

A clip is saved as an MP4 in Movies/Ultraviolet, from the clip player and from the window after making a clip.
Saving ran in Robolectric (Android 9 and 14) with a pretend Twitch and a pretend media store. Nothing ran on a phone, and the
clips' file host was out of reach, so no real clip was downloaded.

## How it works
- `downloads/ClipSaves.kt`: one WorkManager job per clip (`save_clip:<slug>`), which is also where the buttons read the state from. It asks
  for the clip's files anew, as their addresses run out, and takes the best quality, whatever the player shows. No new request to Twitch.
- A clip made just now has no files yet: it is asked for every 5 s, for a minute.
- A lost connection or a cut-off file is tried again three times; a clip that is gone or a full phone is said at once.
- `downloads/ClipFiles.kt`: Android 10 and newer go through the media store and need no permission. Android 8 and 9 write to the folder and
  ask for the storage permission (`maxSdkVersion` 28). A file shows up only once it is whole.
- "Saved" is looked up in the gallery, so a deleted clip can be saved again. WorkManager forgets finished jobs after a while: the button
  then offers to save again, which makes a second copy.
- With the data saver set, clips wait for Wi-Fi, like video downloads.

## Choices
- Ordinary files instead of the Downloads list: clips are to keep and share, and the gallery manages them.
- No button in clip lists or on chat's clip cards: the player is one tap away.
- New texts are English only, as usual.

## To check on a phone
- [ ] Save a clip from the player: the ring fills, a message says where it is, and the gallery shows it with picture and sound.
- [ ] Tap the check mark: Open and Share video work, also into another app.
- [ ] Make a clip, tap *Save to phone* right away, and leave the app: the clip is saved under its channel and title.
- [ ] Cancel halfway: nothing is left in Movies/Ultraviolet.
