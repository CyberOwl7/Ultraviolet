# Event bars without an app update

The app reads [`events.json`](events.json) from this repository's default branch by itself (at most every 30 minutes, when a
channel is opened) and shows what it says. A copy goes into each build for phones that can't reach GitHub.

**To publish a change: edit `events.json`, run `./gradlew :core:twitch:test --tests '*EventBookTest*'`, merge it.** Phones have
it within the hour. No version, release or changelog entry is needed.

Twitch's own numbers (level, gifts left, goals, leaderboards, sponsors, hype trains) don't come from this file: the app reads
them live from Twitch, for any event of a kind it knows. The file adds what isn't in that data, and events of new kinds.

A part the app can't read is left out and the rest is used, so a mistake here never takes anything else away.

## Dates, texts, looks

- `from`, `until`: ISO dates with a time zone (`2026-12-31T23:59:00-08:00`). Leave one out for no limit.
- Texts are either one text (`"Bonus Round"`) or one per language: `{"en": "…", "de": "…", "pt-BR": "…", "zh-Hans": "…"}`.
  English is used where a language is missing. At most 600 characters.
- `style`: `background` runs into `deep`; `accent` is the progress bar; `text` the letters; `image` a small square picture
  (https). Colours are `#RRGGBB`. All of them can be left out.
- Links and pictures must be https. Links only open when the viewer taps the button.

## `giftEvents`: names and looks for Twitch's gift sub event

While Twitch sells gift subs cheaper, channels have a bar with a level ("Level 2, 2 more gift subs to reach Level 3"). The app
shows it by itself; without an entry here it is called "Gift sub event" and has the app's own colours. An entry gives it:

- `id`, `from`, `until`, `name`, `about`, `link`, `style`.
- `partner`: the company behind it (`name`, `until`, `style`), shown in the channels where Twitch asks for it.
- `last`: another `about` and `style` for the last hours (`from`).

## `bars`: whole new bars

| Field | |
|---|---|
| `id` | A name of its own. A viewer who closes the bar doesn't see this `id` again. |
| `title` | Needed. |
| `text` | A second line. |
| `details` | Longer text, in the window that opens on a tap. |
| `button`, `link` | A button in that window and where it leads. |
| `from`, `until`, `style` | As above. |
| `where` | `{"channels": ["<ID>"], "categories": ["<ID>"]}`: only there. Left out: in every channel. |
| `version` | Leave out. A later app version may add things to bars; older apps skip bars with a higher number than theirs (1). |
| `source` | Live numbers from Twitch, see below. |

### `source`: live numbers

A question to Twitch's website API (`gql.twitch.tv`), which the app asks signed out with the channel's ID as `$id`:

```json
{
  "id": "example-train",
  "title": "Level {level}",
  "text": "{left} more gift subs to reach Level {next}",
  "source": {
    "query": "query($id: ID!) { channel(id: $id) { hypeTrain { promoExecution { expiresAt progress { level { value } goal progression } } } } }",
    "values": {
      "next": "channel.hypeTrain.promoExecution.progress.level.value",
      "level": {"of": "next", "add": -1},
      "goal": "channel.hypeTrain.promoExecution.progress.goal",
      "now": "channel.hypeTrain.promoExecution.progress.progression",
      "worth": "channel.hypeTrain.promoExecution.config.participationConversionRates.0.value",
      "left": {"of": "goal", "minus": "now", "over": "worth"},
      "ends": "channel.hypeTrain.promoExecution.expiresAt"
    },
    "shownWhen": "goal",
    "current": "now",
    "target": "goal",
    "endsAt": "ends",
    "everySeconds": 60,
    "topic": "promo-train-events-v1.{channel}"
  }
}
```

- `values` name what is taken from the answer: a path (a number picks from a list), or something worked out from values above
  it: `(of - minus) / over + add`, rounded up when divided. `{name}` puts a value into a text; a text with a missing value
  isn't shown.
- `shownWhen`: no bar while this value is missing, `false`, `0` or empty.
- `current` and `target` draw a progress bar, `endsAt` a countdown.
- `everySeconds`: how often to ask (30 to 3600, else 120). `topic`: a live topic of Twitch's; each message asks again at once.

Only questions that read are taken: the app refuses anything with `mutation` in it, and never sends the login with them.

## `off`

Built-in parts to switch off for everyone, should Twitch change something and they show nonsense: `gifts`, `leaderboards`,
`goals`, `sponsors`, `charity`, `extensions`.
