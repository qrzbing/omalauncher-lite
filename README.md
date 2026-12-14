# Omalauncher Lite

A lightweight Android home launcher based on [Omalauncher v1.19.0](https://github.com/SimonSchubert/omalauncher/tree/ede7540949dfbb0eae24870b8fd7d193515aa5e5),
without the embedded Linux/proot environment, terminal or built-in agent, while keeping
[Omarchy](https://omarchy.org) themes, wallpapers and native OWL widgets. Its own Android
package, `dev.omalauncher.lite`, can be installed alongside the upstream app.

- Vertically scrollable home screen by default (`home.vertical-scroll`, toggleable in Style to switch back to one-screen pages with a separate saved arrangement).
- Built-in Windows Phone style alphabetized app list on the right side page with Chinese pinyin grouping (`A–Z` / `#`), pinyin & initials search, A–Z jump grid, most-used apps and long-press actions.
- Long-press a pinned app and use its corner arrow to cycle between 1×1, 2×2 and 4×2 cells; dragging or resizing over other tiles pushes them smoothly downward without disturbing empty gaps.
- Windows Phone style live tile unread badges and notification previews on pinned apps, plus per-app custom names and icons (from icon packs, local images or system defaults).
- Choose bundled, community or custom themes and wallpapers, or enable automatic wallpaper rotation in Style (Bing, Chrome NTP, Google Earth View, local folders, custom URLs and theme backgrounds) with crossfade transitions, frosted wallpaper behind menus/settings, and optional phone wallpaper sync.
- Swipe down on home for notifications, quick settings or a left/right split shade, plus a bundled Chinese Xiaomi weather widget and an optional ColorOS 16 LSPosed helper module in `tools/coloros-launcher-fix`.
- Export and restore your launcher configuration (layout, style, widgets, live tile settings, custom icons/names, themes and preferences) as a ZIP archive from Settings › Backup & restore.
- Edit OWL widgets, theme colors and layout in the configuration editor. OWL supports native drawing, HTTP and WebSocket data, Android data and actions, Android system dictation, and Browser tiles using Android System WebView.
- Install and update compatible widgets from the [community store](https://github.com/SimonSchubert/omarchy-widgets), or import a shared link from the launcher's import menu. Share widgets as links or QR codes.

Requires Android 10 or later. Release builds support arm64. Debug builds also support x86_64.

## Build and install

Run Gradle with JDK 25. The OWL module uses a JDK 17 toolchain. Install
Android SDK platform 37.1, build-tools 36.0.0, NDK 30.0.16248370 and CMake
3.22.1. Point `ANDROID_HOME` at the SDK.

```sh
./gradlew :app:installFossDebug
./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar
./gradlew :app:assembleFossDebug :app:lintFossDebug
./gradlew :app:assembleFossRelease
```

The [releasing guide](docs/RELEASING.md) covers versioning, release signing and GitHub Releases.
See the [OWL documentation](app/src/main/assets/widgets/README.md) and
[repository instructions](AGENTS.md) when working on widgets or the launcher.

## License

Omalauncher is copyright Simon Schubert and contributors under the
[MIT license](LICENSE). This fork retains the original artwork and
theme assets. See [THIRD_PARTY.md](THIRD_PARTY.md) for their attribution and terms.

Build and device verification records: [delivery report](docs/DELIVERY.md) and
[v1.19.0 sync report](docs/UPSTREAM-SYNC-1.19.md).
