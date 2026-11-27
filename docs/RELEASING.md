# APK builds

Build the FOSS release APK with JDK 25 and the Android SDK packages listed
in [README.md](../README.md).

```sh
./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar
./gradlew :app:assembleFossDebug :app:lintFossDebug
./gradlew :app:assembleFossRelease
sha256sum app/build/outputs/apk/foss/release/app-foss-release.apk
adb install -r app/build/outputs/apk/foss/release/app-foss-release.apk
```

The release APK is arm64 and minified by R8. Both build types use Android's
local debug key. Keep the same key to install a later build over an existing
Standalone installation. Use `scripts/release-smoke.sh <adb serial>` on
an arm64 device to check repeated cold starts of the release build.

The GitHub Actions release-build workflow can also be run manually. It
uploads the APK, SHA-256 checksum and R8 mapping as workflow artifacts.
Local mapping files are under `app/build/outputs/mapping/fossRelease/`.
The launcher itself is updated by manually installing an APK.
