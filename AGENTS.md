# Working on Omalauncher Standalone

Read [README.md](README.md) and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
For OWL widgets, see [the language guide](app/src/main/assets/widgets/README.md)
and its `docs/` folder.

## Build and test

Run Gradle with JDK 25, with a JDK 17 toolchain available for OWL. Set
`ANDROID_HOME` with SDK platform 37.1, build-tools 36.0.0, NDK 30.0.16248370
and CMake 3.22.1 installed. Run both checks before calling a change done.

```sh
./gradlew :owl:test :app:testFossDebugUnitTest :owl:owlJar
./gradlew :app:assembleFossDebug :app:lintFossDebug
```

- Tests are in `owl/src/test` and `app/src/test`. The local JNI parity tests
  use a host C compiler. New behavior gets a test where the code allows one.
- With more than one device connected, set `ANDROID_SERIAL` before `installFossDebug`.
  The installed package is `dev.omalauncher.standalone`.
- To start the launcher from ADB, use the full activity class name.
  `adb shell am start -n dev.omalauncher.standalone/dev.omalauncher.MainActivity`

## Repository rules

- Preserve existing Standalone data. Use a `Versioned` migration or a
  `ManagedFiles` policy as described in [Architecture](docs/ARCHITECTURE.md).
- OWL language changes go into the next unreleased `Compiler.LEVEL`. Check
  `CHANGELOG.md` to see whether the current level has shipped. Record changes in
  `SINCE` in `Schema.kt`, `assets/widgets/docs/versions.md` and the relevant widget docs.
- Avoid `inline` functions in owl that the app calls. OWL targets JVM 17
  and the app targets JVM 11.
- Put UI text in `res/values/strings_<area>.xml` with a translation in every
  `values-*` folder. Match the English casing and use informal German.
  Compiler errors, logs and stock OWL code stay English.
- Keep `generateLocaleConfig` disabled. Android Settings can crash when
  switching a launcher's language through the system locale picker.
- Limit changes to the task.

## Commits

Use one subject line, written as a sentence about what changed for the user
and why. Add `(#N)` when there is an issue or PR. Stage files by name.
Update the changelog when preparing a release.
