# Password managers and the "not official" notice

The twitch.tv login is recognizable to password managers as far as the app can make it so, and the app says it isn't Twitch's. Not
run on a phone.

- The password is typed on twitch.tv's page in `LoginWebView`. Android's autofill gets the web view as part of the screen (checked
  with the framework's own `AssistStructure` in Robolectric); the web view itself reports the page's address, which Robolectric can't show.
- `asset_statements` in the manifest names twitch.tv as the site the login is for. It is one-sided. Google's password manager wants
  the site's `assetlinks.json` to list the app too, and only Twitch can add that. Android's guidance for autofill services without such
  a link is to ask the user first. No passkeys in the web view for the same reason.
- A login field of the app's own would be recognized no better, and the app would then see the password: not done.
- `UnofficialNotice` is on the login screen and at the end of Settings, `UnofficialLine` over the login pages. The wording is
  what the developer asked for: a hobby project, and the Twitch Partner part is there for transparency only. All 14 languages have it.
- Fixed on the way: in German on a 360 dp phone the row under the login page took all of its height.

To check on a phone: log in inside the app with a password manager on, from the login screen and from *Settings › twitch.tv login*.
