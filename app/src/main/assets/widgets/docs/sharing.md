# Sharing

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

The **widget store** (long-press empty space on the home screen) installs reviewed widgets from
https://github.com/SimonSchubert/omarchy-widgets. To publish one you made, long-press it and tap
**share**: the native share screen creates a link or QR code, runs a static check, and can open
a browser issue form for manual submission. The browser form uploads the file to a temporary paste;
the user completes the issue. Files can also be submitted manually as `widgets/<github-username>/<name>/widget.owl`
(or `apps/.../app.owl`, `faces/.../face.owl`, `panels/.../panel.owl`, with later pages as `page-2.owl`, ...).
The store installs only files accepted by this branch's final compiler, including every page of a face.
Catalog metadata is a preview of compatibility, and downloaded contents are always checked.

The store needs:

- `meta` with a `description` (10-200 characters), a `version` and a `license`, and ideally a `category`:
  `news`, `dev`, `productivity`, `drawer`, `time`, `world`, `sport`, `finance`, `media`, `games`, `pets`, `fun`, `home` or `system`
- nothing personal: no tokens, personal paths or hard-coded location
- a higher `version` for each update
- ideally a `preview.png` next to it: a rendered widget preview will do

The repo's CI checks the rules and summarizes every command for the reviewer. Store installs go on
the page you're on; `page:` and `order:` in the file only apply to widgets you add yourself.

To pass a widget on without the store, share it as a link or QR code: the whole file is in it,
after the `#` of `https://simonschubert.github.io/omarchy-widgets/w#owl1.<data>` (raw DEFLATE, then
unpadded base64url), so it never reaches a server. One code holds about 2.9 KB of that, which most
widgets under 6 KB fit; a bigger file is uploaded publicly to dpaste.com for 7 days, and the code holds
`…/w#dpaste.<id>` instead. `page:` and `order:` are left out of what's shared, so it goes where the
receiver is. Scanning it opens the launcher, which lists every command the widget runs and
flags risky ones before it adds it as `shared-<name>.owl`: nobody reviewed it. On Omarchy, the Widgets
app's **Share…** shows the code, and `omarchy-widgets share` / `omarchy-widgets import` make and read
links.

Links retain the upstream format. The standalone package may need its manual link-import entry because the upstream web page targets the original application.

Panels can be shared from settings › gestures and installed from the panel store. Installing asks which
gesture opens the panel; removing it restores that gesture to its default.
