# Home-screen widgets and apps

Each `*.owl` file in this folder is a widget on the Android home screen,
written in OWL, a small declarative language in the spirit of QML. Its first
word says what it is: `widget "name" { }` is a home-screen tile, `face "name" { }` a face, a whole home page
left of your first one (docs/faces.md), and `app "name" { }` an app in the app drawer that opens full screen
(docs/apps.md). `panel "name" { }` is a view a swipe on home opens (docs/panels.md), and
`strip "name" { }` is the recent-app strip (docs/strip.md).
Save files with the native configuration editor; changes reload automatically. Configuration and state live in this
application's private files directory: `widgets/`, `home/`, `style/` and `widget-state/`.
Compile errors appear on the tile and in `widgets/.errors/<file>.txt`. The desktop checker is `java -jar owl.jar check <file>`.

This branch implements Android-only OWL at level 30. It keeps native rendering, HTTP/HTTPS, WebSocket,
Android phone sources, Browser and Input. Files using removed Linux, terminal or agent capabilities are rejected,
including optional sources and click actions. Store installs, updates, shared links and local files use the same compiler.

Widgets sit on a grid of roughly square cells, 6 columns by default (a phone
has about 12 rows), bordered like Omarchy windows and colored by the current
Omarchy theme. Users move and resize them on the phone; where everything is
lives in home/layout.toml, which you can edit too (see
docs/home.md). The launcher puts a new file on home itself, by its `page:`, `order:` and `size:`:
don't add it to layout.toml, move it there afterwards if it should be elsewhere.

```owl
widget "memory" {
  meta { owl: 5 }
  page: 1                 // home page it starts on, 1-based; then layout.toml says
  order: 2                // placement order on the page when first placed (lower = first)
  size: 3x4               // size in grid cells when first placed: columns x rows
  minSize: 2x3            // users can't shrink it below this
  // lock: playing        // holds the home screen still while true, for a game or a drawing pad (owl 18)
  // fps: busy ? 30 : 10  // frames a second a `time` animation needs, up to 60; fewer save battery (owl 19)

  source sys = android.system every 5s
  let used = sys.memory.used
  let total = sys.memory.total
  let pct = total ? used / total * 100 : null
  let hist = history(pct, 40)

  onTap: launcher("settings")

  Column {
    Text { text: "memory"; style: muted }
    Text { text: "${round(pct)}%"; style: title; color: pct > 85 ? red : foreground }
    Progress { value: pct; animate value: spring() }
    Sparkline { values: hist; min: 0; max: 100; area: true; fill: width; weight: 1 }
  }
}
```

Every property is a live expression: when a source updates, only the parts
that read it redraw. Properties are separated by newlines or `;`.

## The language in brief

A file holds declarations, then the nodes it shows:

- `source x = http("https://...") every 5m json` fetches from Android. Plain HTTP is supported too.
  `ws("wss://...")` listens to a WebSocket; `clock` and `android.*` provide time and phone data.
- `state x = 0` is a value handlers change (`persist` keeps it across restarts), and `let x = ...` a value worked
  out from the others, again whenever they change.
- Nodes are `Name { prop: value; ...children }`, with `if c { } else { }`, `for x in list { }` and `let` among them.
  `Column`, `Row`, `Box`, `Grid` and `Flow` lay out; `Text`, `Button`, `Image`, `Progress`, `Ring`, `Sparkline`,
  `Slider`, `Input`, `Canvas`, `Shader` and `Spacer` show things. Every node takes `width`, `height`,
  `weight`, `fill`, `padding`, `background`, `radius`, `visible` and more.
- Handlers, like `onTap: count = count + 1`, set state and run actions: `androidApp("org.pkg")`,
  `url("https://...")`, `notify("title", "text")`, `post(url, body)`. An API key or a token is a
  `state key = null secret`, typed in on the phone.
- Text interpolates (`"${round(pct)}%"`). What's missing is `null`, never an error, and shows as `…`; `a ?? b` is b
  while a is null. Lists have `map`, `filter`, `sortBy` and the rest. Colors are the theme's names (`accent`,
  `foreground`, `muted`, `red`, ...), so widgets follow theme changes.
- `meta { owl: 12 }` says which version of the language the file needs. Declare the highest it uses; without it,
  it's 1. This launcher has 30.
- Text is written in the language of whoever uses the widget. One meant for the store keeps its text in
  `strings { en { ... } id { ... } }` and shows `str.name`, the phone's language's (owl 16, see Text in more
  languages in docs/declarations.md).

## The docs

The rest is in `docs/`. Read the ones for what you're making before you write: a widget usually needs
declarations.md, nodes.md, expressions.md and handlers.md; a face, an app, a panel or the strip their own file too.

| read | for |
|---|---|
| docs/declarations.md | sources (`http`, `ws`, `clock`), state, lets, triggers (`every`, `every frame`, `at`, `when`, `on`, `on … each`), putting values into URLs and state persistence |
| docs/android.md | the phone's data: battery, media, notifications, volume, the next alarm, modes, apps, the drawer, AirPods |
| docs/expressions.md | operators and every function, dates and times, numbers, changing lists and maps, chance |
| docs/nodes.md | every node and its properties, the tile's size, text in pieces, fonts, gradients, frosted glass, images from the web, components, Browser |
| docs/handlers.md | handlers, every action, sending to web APIs with `post`, tokens and passwords, sounds |
| docs/drawing.md | Canvas, 3D scenes and Shader |
| docs/screens.md | a widget's full-screen view behind its tile |
| docs/faces.md | faces: a whole home page |
| docs/apps.md | apps in the app drawer, and their icons |
| docs/browser.md | a web page in a tile: `Browser`, and `web` to steer it |
| docs/panels.md | panels a swipe opens, the app drawer among them |
| docs/strip.md | the strip of recent apps above home's prompt bar |
| docs/home.md | home's layout.toml and native configuration editing |
| docs/sharing.md | the widget store, and sharing a file as a link or QR code |
| docs/versions.md | what each owl version added |

## Mistakes to avoid

OWL looks like QML and JavaScript but isn't either; these are what code written from habit gets wrong:

- No exponent literals: `1e9` is "unknown unit 'e'", since letters after a number are a unit (`5m`, `3x2`). Write `1000000000`.
- A `let` reads only the lets above it (triggers and handlers can read any). Order them so each comes after what it uses.
- A `let` inside a node is for its children, not for that node's own properties: `Column { let k = 3; width: k }` is "unknown name 'k'". Put it on the parent.
- An arrow function can't be kept in a `let` and called: `let f = x => x * 2` then `f(3)` is "unknown function 'f'". Write the expression out where it's used, or make a component for repeated nodes.
- Words like `start` and `title` stand alone, as in `align: start`; in an expression they're names, so `align: mine ? start : end` is "'start' isn't a value here". Quote them there: `align: mine ? "start" : "end"`, `style: big ? "title" : "body"`. Colors are values, so `color: hot ? red : foreground` works as it is.
- Handlers and `animate` go inside a component, not where it's used: `Chip { label: "a"; onTap: n = 1 }` is an error. Wrap the use instead, `Box { onTap: n = 1; Chip { label: "a" } }`.
- `animate offset` follows the finger only during the same node's `onDrag`: `Box { onDrag: x = x + dx; Row { offset: [x, 0]; animate offset: spring() } }` lags behind the finger. Put `offset`, `animate offset`, `onDrag` and `onDragEnd` on one node (owl 13).
- `on x { }` doesn't run for x's first value, so to save what a source fetched the first time, write `on x first { }` (owl 9).
- `Progress`, `Ring`, `Slider` and other nodes with a default size lose it once they have `width`, `height`, `size`, `fill` or `weight`: `Progress { fill: width }` is zero high. A Progress is full width already; leave `fill` off, or give it a `height`.
- In a handler each statement sees the writes before it: read what a later statement needs before changing it.
- Never write an API key, a token or a password into the file: keep it in `state key = null secret`, asked for with `Input { password: true }`, and write it out in each request's headers, `{Authorization: "Bearer ${key}"}`, or as `enc(key)` in its URL; a `let` can't hold it (owl 12, see Tokens and passwords in docs/handlers.md).
- `random()` and `shuffle(list)` only work in handlers and a state's first value; for values that look random but stay put, use `hash` (see Chance in docs/expressions.md).

## Examples

Read the one closest to what you're making before you start. Files at the top of this folder are in use
already (on home, or as the drawer and the strip); the rest are in `examples/`, off home until you move one up into this folder. Examples without `meta { owl: … }` are written for owl 1,
so they don't use what came later, like `if` in handlers or a Row's Texts as wide as their text; the
docs say what's current.

| to learn | read |
|---|---|
| a clock and theme data | `examples/10-clock` (clock, Android theme name) |
| the web | `examples/50-weather` (http), `10-today` (weather, Input for a city, persist), `examples/75-live-price` (ws: a WebSocket, greeting each connection, every message) |
| the phone's own data | `examples/40-battery` (Ring), `examples/85-quick` (alarm, modes, torch), `examples/97-now-playing` (media, album art), `examples/98-notifications`, `examples/99-volume` (Slider), `examples/airpods` (AirPods' batteries and settings, a screen), `examples/calendar` (the phone's calendars, asked for on a tap), `examples/messages` (SMS), `examples/phone` (calls, contacts and dialling), `20-fetch` (phone data) |
| state, buttons and timers | `examples/91-focus` (persist, `at`, notify), `examples/87-breathe` (a session paced by the clock), `examples/88-notes` (Input, a saved list) |
| drawing | `examples/90-analog-clock` (Canvas), `50-koi` (pixel art, taps), `60-owl` (sprites, a pet that keeps its state), `examples/92-aurora` and `examples/89-lava` (Shader) |
| a game | `examples/space-bounce` (an app: `every frame` moving things by their speed, steering by tilting with `android.motion`, aiming with a finger, a Shader grid behind a Canvas), `examples/sky-raid` (a pixel-art scrolling shooter: sprites in one palette, a pixel font drawn with `sprite`, scrolling ground from a Shader, stages and a boss, keeping under the 2000 drawing calls), `examples/sunset-heist` (a 3D city seen from above, made from a seed: two scenes on one camera, the ground first; traffic on a road grid, police that chase, getting in and out of seven kinds of vehicle, each a convex body made with `mesh` so it never sorts wrong, jobs, guns with auto-aim and a held fire button, health and armor, pickups placed from the seed that come back after a while, police that follow the road grid and get out to chase on foot, a minimap; a joystick wherever the thumb goes down, from `onTouch`), `examples/canyon-run` (3D: a Canvas `scene` of terrain tiles laid end to end, models spawned ahead and dropped behind, hits as distances, a camera following the ship, `project` for a sun behind the scene) |
| faces, a whole page | `examples/00-start` (frost, Grid, spans), `examples/01-minimal`, `examples/02-pixel` |
| panels and the prompt bar | `drawer.owl` (lazy lists, search with rank, Popup) |
| the strip above the prompt bar | `strip.owl` (android.strip, a Row that scrolls, a long-press menu), `examples/strip-pinned` (apps kept in place, sized to fit) |
| a web page in a tile | `examples/46-browser` |
| an app that sends | `examples/ntfy` (two views with `back`, a source whose URL takes a state, `post` with a JSON body, and what it answers shown at once), `examples/github-inbox` (a token kept as a `secret`, `post` with `method: "PATCH"`) |

## Limits

A widget's tile has at most 500 nodes (a face, an app, a panel, the strip or a widget's `screen { }` 1000), 4000 drawing calls per frame, lists of 1000
items, 64 images and 128 SVGs on show at once (a view with more draws only those, and says so
in `.errors/`), and a step budget per update. Launchers before owl 28 stop at 2000 drawing calls
and 32 images: a file that needs more declares `owl: 28`. A widget that draws slowly animates at
half rate (an app with `fps: 60` keeps its 60). Errors never take the home screen down: the failing value shows `…`
and the message goes to `.errors/`.

## Tips

- One small, focused widget per file; name files `NN-name.owl` to order them.
- The phone is portrait: 6 columns, ~12 rows. A full-width widget is `6xN`,
  half-width `3xN`. Set `minSize` to what the layout still fits in. For the whole screen, write a face.
- Use `weight: 1` to fill leftover space and `fill: width` to stretch across.
- A `Text` without `width`, `weight` or `fill` takes the full width, except in a `Row` or `Flow` since owl 10,
  where it's as wide as its text, or in an unsized Column in one since owl 11. Before owl 10, give the Texts next to a `weight: 1` one a `width`, or the
  weighted one is squeezed to nothing.
- Look at the examples for patterns: Examples, above, says which one shows what.
