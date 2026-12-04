# Prism Android

Prism Download Manager for Android — Kotlin Jetpack Compose UI + Rust engine
(`prism-core` / `prism-torrent` from
[FortoGraphy/prism-download-manager](https://github.com/FortoGraphy/prism-download-manager))
via UniFFI. MIT licensed; the upstream desktop project is MIT licensed too.

## Layout

- `rust/prism-ffi/` — UniFFI bridge crate, exposes the Rust engine as
  `libprism_ffi.so` + Kotlin bindings.
- `android/` — Android Studio project (Gradle Kotlin DSL, Jetpack Compose
  Material 3, ForegroundService).
- `.github/workflows/build-android-apk.yml` — GitHub Actions: clones upstream,
  cross-compiles the `.so`, generates the bindings, builds a debug APK.
- `upstream/` — upstream clone, **not committed** (CI clones it; locally:
  `git clone https://github.com/FortoGraphy/prism-download-manager.git upstream`).

Details, including the build steps and the API-alignment notes, are in
[android/README.md](android/README.md).
