# APK builds and releases

Build the FOSS release APK with JDK 25 and the Android SDK packages listed
in [README.md](../README.md).

```sh
./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar
./gradlew :app:assembleFossDebug :app:lintFossDebug
./gradlew :app:assembleFossRelease
sha256sum app/build/outputs/apk/foss/release/app-foss-release.apk
adb install -r app/build/outputs/apk/foss/release/app-foss-release.apk
```

## Versioning

`versionName` tracks the upstream Omalauncher base version followed by `-l<n>`
for Lite revisions:

- `1.19.0-l0`: initial Lite build on top of Omalauncher `1.19.0`.
- `1.19.0-l1`, `1.19.0-l2`, ...: subsequent Lite improvements on `1.19.0`.
- `1.20.0-l0`: first Lite build after merging upstream `1.20.0`, followed by `l1`, `l2`, etc.

`versionCode` encodes `<major><minor:2><patch:2><lite:2>` (e.g., `1.19.0-l0` → `1190000`,
`1.19.0-l1` → `1190001`, `1.20.0-l0` → `1200000`).

## Release signing

The release APK is arm64 and minified by R8. When a gitignored `keystore.properties`
exists in the repository root, `:app:assembleFossRelease` signs with that release
keystore (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); otherwise local
builds fall back to Android's debug key.

Keep the release keystore backed up safely so future releases can upgrade in place.
Switching from an older debug-signed build to a release-signed APK requires
uninstalling the debug-signed install first.

Use `scripts/release-smoke.sh <adb serial>` on an arm64 device to check repeated
cold starts of the release build.

## GitHub Actions releases

Pushing a tag that matches `v<versionName>` (for example `v1.19.0-l0`) triggers
`.github/workflows/release.yml`, which signs the APK using the repository's
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` Actions
secrets, uploads the APK, `SHA256SUMS` and R8 mapping as workflow artifacts, and
publishes a GitHub Release. The workflow can also be run manually via
`workflow_dispatch` to build artifacts without creating a release.
