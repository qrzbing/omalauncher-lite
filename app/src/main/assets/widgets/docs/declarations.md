# Declarations

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

## Declarations (top of the file)

| declaration | meaning |
|---|---|
| `source x = http("https://...") every 10m` | an HTTP GET from Android, no curl or shell needed. Takes `json`, `timeout` and `status` (with `status`, `code` is the HTTP status and `ok` means 2xx), and optionally headers: `http(url, {Accept: "application/json"})`, and `pin:` for a server with a certificate of its own (owl 17, see Sending). A response over 1 MB fails (`the response is over 1 MB`), and the interval is 5 s or more. A URL can hold values, through `enc()` (see Values in URLs); it's fetched again as soon as it or the headers change (an answer that comes after they changed is dropped, so another account's data never shows), and a `null` URL pauses the source, keeping its last value: `http(tab == "news" ? "https://..." : null)` fetches only while that tab shows. A failed fetch (offline, an error status, a rate limit) is tried again after 30 s |
| `source x = ws("wss://...")` | a WebSocket from Android (owl 17): every message the server sends becomes the new value. Takes `json`, headers and `pin:` like `http`, and `status` for `{out, open, err}`: the last message, whether it's connected, and why it last failed. Connected while its page shows, again when its URL changes, and again after it drops; a `null` URL keeps it closed. `send(x, message)` talks back, and `on x each { }` runs for every message. See WebSockets in docs/handlers.md |
| `source now = clock every 1s` | Unix time in seconds, with no shell involved. Use `fmtTime(now, "HH:mm")` |
| `source bat = android.battery` | the phone's own data, from Android: the battery, what's playing, notifications, volume, the next alarm, modes, apps, the drawer. See docs/android.md |
| `state x = 0` | a value that handlers can change. Add `persist` to keep it across restarts: `state endsAt = 0 persist` |
| `state token = null secret` | a token or password: kept across restarts encrypted, never in the persisted values, and it only goes into `http(...)`'s, `post(...)`'s and `ws(...)`'s headers, `post`'s body and `send`'s message, into their URL as `enc(token)`, or `token == null` (or `!= ""`) to see whether it's set, with the server written out in the URL; anything else that reads it is an error. Use it for every API key, token and password. See Tokens and passwords in docs/handlers.md (owl 12) |
| `let x = expr` | a derived value, recomputed only when what it reads changes. It can use sources, state and earlier lets |
| `let h = history(x, 60)` | the last 60 values of `x`, sampled whenever a source updates (for Sparkline). With `persist` it survives restarts, unless it's older than it would take to fill |
| `let p = prev(x)` | the previous value of `x`, for rates: `let rate = (bytes - p) / 5` |
| `component Name(a, b = 1) { ... }` | a reusable node; use it as `Name { a: 1 }` |
| `asset logo = base64"iVBOR..."` | an embedded image (under 2 MB) for `Image { src: logo }`, or a font for `font: logo` (owl 10, see Fonts in docs/nodes.md), so the widget is one self-contained file |
| `strings { en { title: "today" } id { title: "hari ini" } }` | the text a person reads, in more than one language: `str.title` is the phone's language's, or en's where it has none. See Text in more languages (owl 16) |
| `meta { description: "..."; version: "1.0"; license: "MIT"; category: "news" }` | needed to publish to the widget store (see docs/sharing.md) |
| `meta { owl: 12 }` | the language version the file needs (this launcher has 30; the default is 1). Older launchers say "update the launcher" instead of failing on what they don't know. Using what a later level added without declaring it is an error; docs/versions.md lists what came when |
| `onTap: ...` | runs when the tile (not a button inside it) is tapped |
| `screen { ... }` | a full-screen view of the widget, opened with `screen()`; see docs/screens.md (owl 5) |
| `every 10s { ... }`, `at t { ... }`, `when c { ... }`, `on x { ... }` | statements that run without a tap; see Triggers |
| `padding: 12` / `background: ...` | the tile's padding (dp) and background |
| `lock: playing` | holds the home screen still while it's true and the tile shows: no page turn, swipe up or long press, so a game's or a drawing pad's swipes stay its own. Back and the chip it puts at the top let go until it turns false. Something that changes, never a fixed `true` (owl 18) |
| `fps: hopping ? 30 : 10` | how many frames a second its `time` animation gets, 1 to 60 (60 without it): a pet that blinks and breathes needs 10, a slow drift 15 to 20, smooth swimming or a spinner 30, a game 60. Worked out as it changes, so it can rise for a moment after a tap and fall back. Fewer frames are less battery for as long as the page shows. A `time` in it doesn't keep the animation running on its own (owl 19; faces, apps and panels take it too). A widget that draws slowly, over 4 ms a frame, animates at half rate; an app that says `fps: 60` keeps 60 however long it draws, so a game doesn't lag behind the finger |

Sources run while their page (or a neighbour) is on screen. HTTP errors go to `.errors/`.
Legacy empty package declarations such as `requires { pacman: [] }` are accepted as no-ops;
nonempty or computed package dependencies are unsupported in Android-only OWL.
With `status`, the result is `{out, err, code, ok}`: `out` is parsed with `json`, `code` is the HTTP
status and `ok` means 2xx. Plain HTTP and HTTPS are supported; secrets require HTTPS.

```owl
source w = http("https://wttr.in/?format=j1") every 30m json timeout 20s status
Text { text: w == null ? "…" : w.ok ? "${w.out.current_condition[0].temp_C}°" : "offline" }
```

### Persisting

Persisted values are kept by the launcher (not in the widget file), per file name, and
must be plain data: numbers, text, lists and maps (not colors). Store times as absolute
Unix seconds (`endsAt = now + 25 * 60`), not countdowns, so they're still right after a restart.

## Values in URLs

The same holds for `http(...)`: put a value into its URL with `enc(value)`, which percent-encodes
it, so a `/`, `?`, `&` or `#` in it can't change the path or add parameters, and keep the scheme
and host fixed text (owl 8):

```
source coin = http("https://api.example.com/coins/${enc(id)}?days=${int(days)}") json   // right
source coin = http("https://api.example.com/coins/${id}") json                          // wrong: not through enc()
source coin = http("https://${enc(host)}/coins") json                                   // wrong: the host is a value
```

The store lists such a URL with `‹value›` where each value goes, and one built any other way as
fetching "a URL put together while the widget runs". The compiler warns about those, with the line and
the fix to make. A fixed base in a `let` counts as fixed text: `let api = "https://api.example.com"`, then
`"${api}/coins/${enc(id)}"`. A value that is a path with `/` in it can't go through `enc()` (it would
encode the slashes): write the fixed parts of the path out and `enc()` only what goes between them.

## Triggers

Statements that run on their own, written like handlers, at the top of the widget (owl 4):

| trigger | runs |
|---|---|
| `every 10s { ... }` | every 10 seconds while the page is live (on screen or next to it), like a source. At least 1 s |
| `every frame { ... }` | each frame the widget draws, while it's on screen, with `dt` the seconds since the last one: for a game that moves things by their speed, `x = x + vx * dt`. As many frames as `fps:` gives, 60 without it, and none while it's off screen or the screen is off; after a pause `dt` is at most 0.1, so nothing jumps. Keep it short: it runs up to 60 times a second (owl 21) |
| `at endsAt { ... }` | when the clock reaches `endsAt`, a Unix time in seconds, even while the page is off screen. Again for each new time; 0 or null means none. A time that passed while the launcher wasn't running runs at the next start, so set it to 0 in the statements. While the phone sleeps it can run a little late, when it wakes |
| `when cond { ... }` | each time `cond` turns true, including when it's already true as the widget starts |
| `on x { ... }` | each time `x` changes, with `value` (the new one) and `old`. Not for its first value, and null (loading) doesn't count as a change. `on x first { ... }` runs for the first value too, with `old` null: for saving what a source fetched, from the first fetch on (owl 9). `on x each { ... }`, for a `ws(...)` source `x`, runs for every message, in the order they came and repeats too, with `value` the message (owl 17); see WebSockets in docs/handlers.md |

```owl
widget "focus" {
  meta { owl: 4 }
  source now = clock every 1s
  source bat = android.battery
  state endsAt = 0 persist
  state slide = 0
  every 8s { slide = (slide + 1) % 3 }
  at endsAt { notify("focus", "time's up"); endsAt = 0 }
  when bat.level < 15 && !bat.charging { notify("battery", "${bat.level}% left") }
  on bat.charging { notify("battery", value ? "charging" : "unplugged") }
  Button { text: endsAt > now ? "${endsAt - now}s" : "start"; onTap: endsAt = now + 25 * 60 }
}
```

`when` and `on` react to what they read: a source only updates while its page is live, so
for a deadline use `at`, which doesn't need one. A trigger that runs more than 10 times a
second is held back and reported (one that changes what it watches would otherwise loop);
`on x each` may run 100 times a second, and `every frame` once a frame.

## Text in more languages

A widget only its owner uses can simply be written in their language. One for the store, which people
read in many languages, keeps the text a person reads in `strings` (owl 16): an `en { }` set with every
text in English, and a set for each other language, named by its code (`id`, `de`, `pt`, `es`, ...).
`str.name` is the text in the phone's language, and en's where that set lacks it or the phone's language
has none:

```owl
widget "inbox" {
  meta { owl: 16 }
  source n = android.notifications
  strings {
    en { title: "inbox"; empty: "all quiet"; count: k => k == 1 ? "1 new" : "${k} new" }
    id { title: "kotak masuk"; empty: "semua tenang"; count: k => "${k} baru" }
  }
  Column {
    Text { text: str.title; color: muted }
    Text { text: n.count == 0 ? str.empty : str.count(n.count) }
  }
}
```

- A text that takes values is an arrow function, called like one: `str.count(n.count)`. Plurals and word
  order go in there, per language.
- Every name in another set must be in en, taking as many values; a set that lacks some gets a warning,
  and those show in English.
- Only the text: names of things from APIs, commands and the phone (apps, songs, cities) stay as they come.
  Dates and numbers follow the phone's language already, through `fmtTime` and `fmtNum`.
- `lang()` is the phone's language code, for an API that takes one: `http("https://wttr.in/?lang=${lang()}")`.
- A widget follows a change of the phone's language when it compiles anew, which the launcher does then.

### Right to left

Arabic, Persian, Hebrew and Urdu are written right to left. A file of owl 27 or later that has a `strings` set for
the phone's language, one of those (`ar`, `fa`, `he`, `ur`, and also `ps`, `sd`, `ug`, `yi`, `dv` and `ckb`), is laid out right to left on that phone:

- A `Row`'s first child is the rightmost, and `Flow` and `Grid` fill from the right.
- `start` is the right side and `end` the left, in `align`, `justify`, and a Text's `align`. `center`, `top`
  and `bottom` stay.
- A `Popup` lines up with its anchor's right edge.
- `padding: [l, t, r, b]` is start, top, end, bottom: its first number is the right side's.

What stays as it is: a `Canvas`, `offset` and a drag's or touch's x (all still count from the left), a `Slider` (its
low end is on the left), `screenLeft` and `screenRight`, and the home screen's pages. Text itself is always written in its own direction,
with or without this: Arabic in a left-to-right widget still reads right to left, only from the left edge.

Any other file stays left to right on every phone, as it was made: one without that language's set (its text shows
in English), and one below owl 27, which was never seen mirrored. So adding an `ar` or `fa` set means looking at the
widget in that language: anything that says "next" or "back" with an arrow or its place (`›`, a bar that fills from
the left) should follow. `lang()` tells which language it is.
