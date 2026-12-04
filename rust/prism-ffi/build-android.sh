#!/usr/bin/env bash
set -euo pipefail

# Requires:
#   cargo install cargo-ndk
#   rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
#   Android NDK r26+ (ANDROID_NDK_HOME set)
#
# Layout: this script lives at <repo-root>/rust/prism-ffi/build-android.sh,
# the Android project at <repo-root>/android/, and the upstream repo at
# <repo-root>/upstream/ (see README.md).
#
# NOTE: paths are relative to the repo root, two levels up from rust/prism-ffi/.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

JNI_OUT="$SCRIPT_DIR/../../android/app/src/main/jniLibs"
KT_OUT="$SCRIPT_DIR/../../android/app/src/main/kotlin"

mkdir -p "$JNI_OUT" "$KT_OUT"

echo "1/2 Cross-compiling libprism_ffi.so for Android ABIs..."
cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -t x86_64 \
  -o "$JNI_OUT" \
  build --release

echo "2/2 Generating Kotlin UniFFI bindings..."
cargo run --features=uniffi/cli --bin uniffi-bindgen generate \
  "$SCRIPT_DIR/src/prism_ffi.udl" \
  --language kotlin \
  --out-dir "$KT_OUT"

echo "Done! Open android/ in Android Studio to build the APK."
