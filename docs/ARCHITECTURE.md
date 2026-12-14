# Architecture

Omalauncher Lite is a Jetpack Compose home launcher. Its application ID
is `dev.omalauncher.lite`. Kotlin, JNI and Android component class names
use the original `dev.omalauncher` namespace. Android stores Lite data
in its own application sandbox.

## Source layout

Kotlin app paths are relative to `app/src/main/kotlin/dev/omalauncher/`.

- The package root contains the Android entry points and `Runtime`, which
  wires the launcher's services together.
- `ui/home/` manages pages, folders, pinned apps, the drawer, widgets and input
  focus. `ui/settings/` contains settings and first-run theme selection.
  `home.vertical-scroll` (enabled by default) gives each tile page a vertical scroll while keeping horizontal paging and full-screen faces (with the Chinese-compatible Windows Phone app list face bundled on page 2).
  `WidgetLayout` versions and saves each mode's cells and page choices separately for every screen; pinned membership stays shared.
  `home/layout.toml` edits the currently selected mode. Returning from apps or switching pages retains scroll position;
  pressing Home again returns to the configured home page's top.
  Selected pinned apps show a corner size button that cycles through 1×1, 2×2 and 4×2 cells (width × height),
  upgrading cached icon bitmaps for larger tiles. Pinned apps also render universal Windows Phone style Live Tiles
  backed by `LiveTileNotifications` (`MediaListener`): 1×1 and 2×2 tiles show the app icon beside the active
  notification count, and 4×2 tiles split into a 2×2 icon/count pane and a 2×2 animated notification preview pane
  with universal avatar extraction (`MessagingStyle`, `largeIcon`, `EXTRA_PICTURE`). Long-pressing an app tile or
  an OWL widget with a `screen { }` exposes a Settings action in `EditBar` (`home/live-tiles.json` via `Versioned`).
  Per-app custom names and icons (drawable picked from an icon pack, per-app icon pack, local image stored in `icons/`,
  or system icon override) are persisted in `home/app-overrides.json` via `Versioned` and apply globally across home,
  folders, drawer, search aliases and strips from both home Settings and drawer/strip Edit.
  Dragging or resizing tiles over other tiles cascades overlapping
  tiles downward from the pre-drag snapshot without compacting empty gaps; dropping an app on another app or folder's
  center still groups them.
  `ui/files/` contains the native configuration editor.
- `apps/` handles Android apps, shortcuts, app usage and icon packs.
  `system/` handles Android permissions, notifications, sharing and locale.
- `theme/` handles bundled and user themes, wallpapers, style and fonts.
  `WallpaperRotator` rotates wallpapers across Bing, Chrome NTP, Google Earth View,
  local SAF folders, custom URLs and theme backgrounds via `style/wallpaper.toml`,
  with crossfade rendering in home and `OmarchyWallpaperService`, background scheduling
  through `WallpaperJobService`, and optional static system/lockscreen sync.
  `storage/LauncherData.kt` defines the private theme, widget, style, wallpaper and
  layout directories. Use these paths when reading or editing configuration.
  `storage/ConfigBackup.kt` exports and restores those user files together with
  typed launcher preferences as a validated ZIP archive via SAF (`ui/settings/BackupScreen.kt`).
- `widgets/` contains the engine and renderers. Each on-screen widget owns
  its state and data sources through `WidgetInstance` in `widgets/runtime/`.
  The engine keeps instances on adjacent pages, while only the current page
  is composed. Values that survive recomposition belong in the instance.
- `net/` contains HTTP, WebSocket and local-network support. The OWL parser,
  compiler, evaluator, store validation and `owl` CLI are in the `owl` module.
- `ui/store/` contains the community component store and widget sharing.
  The same OWL compiler validates local loads, store installs and shared imports.
  An import can be reached by opening the share URL or pasting it into the
  launcher. The QR image is shared through the private `cache/share` provider
  path under the Lite package authority.

## Rendering and input

`app/src/main/cpp/scene3d.c` and `mesh3d.c` accelerate 3D drawing and mesh
processing. `pixels.c` accelerates frost blur and icon masks, and `aap.c`
opens the AirPods Bluetooth socket. The JVM tests compare the rendering
helpers with their Kotlin implementations on the host.

`Browser` embeds Android System WebView (`ui/BrowserView.kt`). It accepts
HTTPS URLs and enables JavaScript and DOM storage only when the widget
requests `js`. Browser tiles share the app's WebView profile. Home input
ownership (`ui/home/HomeInput.kt`) governs touch focus, page gestures, Back
and keyboard avoidance for Browser and OWL Input. Browser script execution
pauses while home is backgrounded or the device sleeps.

`voice/Speech.kt` provides OWL system dictation through Android
`SpeechRecognizer` and the device's recognition activity fallback.

`PhoneCalls` and `PhoneSms` provide OWL call and message data after permission
requests from a touch. Enabling kept calls also records call notifications
through `VoipCalls`; disabling it deletes that recorded history. The FOSS
`ScreenLock` accessibility service implements double-tap and OWL screen locking,
and swipe-down notification / quick-settings shade gestures (including left/right
split and top-of-page overscroll on scrolling home pages). It requests no events
or window content.

The panel store installs panels onto a gesture chosen by the user. Gesture
settings edit panels with the native editor and share them through the same
compiler-checked links and QR codes as widgets. Store ratings are catalog
metadata; they do not invoke models or agents.

## Updates

- `upgrade/ManagedFiles.kt` tracks hashes for files provided by the launcher.
  `Owned` files follow the APK. `Seeded` files receive changes while their
  copies are unedited, and user-deleted defaults stay deleted.
- `upgrade/Versioned.kt` reads versioned settings and JSON. Bump the
  stored version and add a reader migration when formats change.
- OWL widgets declare their language level in `meta { owl: N }`. Update
  `Compiler.LEVEL`, schema history and the bundled docs together. The store
  indexes versions and checks downloaded content before installation.
- Theme releases use the pinned `ThemeStore.OMARCHY_REF`. If it changes,
  run `scripts/fetch-theme-colors.sh` to refresh bundled palettes and the
  list of files downloaded by the theme store.
- APK updates are installed manually. See [Releasing](RELEASING.md).

## Where to change what

- OWL syntax, a node or a builtin involves `lang/` in the owl module, the
  widget renderer or runtime, and the relevant `assets/widgets/docs/` page.
- Add Android data sources in `widgets/runtime/`, wire them in
  `WidgetServices.kt` and `WidgetInstance.kt`, and document them in
  `assets/widgets/docs/android.md`. Update `market/Review.kt` for private
  data, the permission screen when applicable, and the privacy policy.
- Stock widgets in `assets/widgets/*.owl` are seeded. Bump the widget's
  `meta` version and keep its translations current when editing one.
- UI strings live in `res/values/strings_<area>.xml` and each translated
  resource directory.
- Widget previews use the debug renderer with `scripts/store-previews.sh`.
  The checker jar from `:owl:owlJar` also validates widgets on a desktop.

The plans in [docs/plans](plans/) record upstream design history.
