# Home and scripts

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

## Home's layout

`home/layout.toml` is home as it is: its pages left to
right, and where each tile sits. Moving things on the phone rewrites it, and
home follows your edits within a second. A widget's `page:`, `order:` and
`size:` only place it the first time; after that, move it here.

Style → home screen → vertical scrolling (`home.vertical-scroll` in style.toml, on by default) lets each tile page
extend downward, in portrait and landscape, while keeping left/right paging. New tiles fill gaps first,
then extend the page. Faces keep their own full-screen layouts and scrolling.
The two modes save their arrangements separately; this file edits the selected mode.
Adding or removing a tile applies to both modes, with new tiles placed automatically in the other one.
Scrolling a tile's own list takes priority over scrolling home. The bar still opens the drawer
(or swipe up from the recent apps strip if `home.prompt-bar` is hidden in Style).
Home keeps each page's scroll position when you switch pages or return from an app;
pressing Home again returns to the configured home page's top.

Long-press a pinned app and tap its bottom-right arrow to cycle through 1×1, 2×2 and 4×2 cells (width × height).
Larger icons stay centered and follow the existing icon pack and theme. Dragging or resizing a tile over
another pushes overlapping tiles downward in place (previewed live while dragging, snapping back if you move
away), without pulling other tiles upward into empty gaps. Drop an app onto the center of another app or folder
to group them; drop near an edge to push downward instead. On one-screen pages, a push that would exceed the
page height is refused (or swaps when dragging). Moving an app keeps its chosen size. Each screen and scrolling
mode saves its own arrangement and sizes.

```toml
version = 1
columns = 6   # the grid the cells are on; home.columns in ../style/style.toml sets the grid

[[page]]                  # left of page 1: a face fills its page
face = "poster.owl"

[[page]]                  # page 1, where home opens by default: the first page of tiles
tiles = [
  { widget = "50-memory.owl", x = 0, y = 0, w = 3, h = 4 },
  { app = "org.mozilla.firefox", x = 3, y = 0 },
  { folder = "Work", x = 4, y = 0, apps = ["com.slack", "com.android.settings"] },
  { widget = "20-fetch.owl" },   # no x and y: the first free spot, at its size:
]
```

- Pages are `[[page]]` blocks in order: move a block to move the page. The
  first one with tiles is page 1; faces before it are left of it.
  Home opens on page 1 and returns to it when Home is pressed with nothing
  open; `home.home-page` in ../style/style.toml picks another (0 is the face
  left of page 1).
- `x` and `y` count cells from the top left; `w` and `h` are a widget or app's size.
  Apps accept 1×1, 2×2 and 4×2, keeping their current size when omitted (1×1 for new apps).
  Folders are one cell. A tile off the grid or on top of one before it
  takes the first free spot instead.
- `app` is an Android package (`"org.mozilla.firefox"`), an activity with its
  profile when there's more than one (`"com.android.chrome/.Main@10"`),
  `"owl:<file>"` for an owl app. Adding one pins it;
  removing it takes it off home (it stays installed).
- A widget file left out of the file stays where it is, and a new file goes by
  its `page:`, `order:` and `size:`. To take a widget off home, move its file to
  `.removed/`.
- What couldn't be read is in `errors.txt` next to it, and on the phone's home.
  A file that doesn't parse changes nothing, and isn't saved over until it's fixed.

On a foldable, the cover screen has pages of its own, under `[cover]`: the
same tiles, placed for a screen a third as tall. The pages at the top say
what's on home; `[cover]` only says where it goes there. A tile left out of
`[cover]` keeps its place on the cover screen, and without the section the
cover screen starts from the pages at the top, each tile at its own size and
what doesn't fit on to the next page. The launcher writes the section the
first time it's shown on the cover screen; deleting it starts over.

```toml
[cover]
columns = 6

[[cover.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 3, h = 3 },
  { widget = "20-fetch.owl", x = 3, y = 0, w = 3, h = 3 },
]

[[cover.page]]
tiles = [ { widget = "45-poster.owl", x = 0, y = 0, w = 6, h = 3 } ]
```

A Fold's unfolded inner screen shows home's pages two side by side. With
`home.unfolded-layout = true` in style.toml it has pages of its own instead,
under `[unfolded]`, the same way as `[cover]`: one wide page whose tiles can
span the hinge, on a grid of `home.unfolded-columns` (12 by default). The first
time it shows, it starts from the pages at the top as it showed them, pages 1
and 2 side by side as its page 1, 3 and 4 as page 2; after that the two go
their own ways.

```toml
[unfolded]
columns = 12

[[unfolded.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 6, h = 3 },
  { widget = "45-poster.owl", x = 6, y = 0, w = 6, h = 6 },
]
```
