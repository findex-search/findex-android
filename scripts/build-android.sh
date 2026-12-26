#!/usr/bin/env bash
# Builds the Android app: libfindex_android.so per ABI (cargo-ndk), its Kotlin bindings (UniFFI),
# then the APK (Gradle). Run inside the buildbox. Needs ANDROID_HOME (with the NDK), JAVA_HOME (17+).
# Usage: scripts/build-android.sh [debug|release]   (default: release)
set -euo pipefail
variant=${1:-release}
repo=$(cd "$(dirname "$0")/.." && pwd)
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17+}"
ndk_version=27.2.12479018
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$ndk_version"
out="$repo/android/app/build/rust"
rm -rf "$out"
mkdir -p "$out/jniLibs" "$out/kotlin"
cd "$repo"
cargo ndk -t arm64-v8a -t x86_64 -P 30 -o "$out/jniLibs" build --release -p findex-android
target_dir=${CARGO_TARGET_DIR:-$repo/target}
# The scan helper rides along as a "library" so Android extracts it executable.
for pair in arm64-v8a:aarch64-linux-android x86_64:x86_64-linux-android; do
  cp "$target_dir/${pair#*:}/release/findex-scan" "$out/jniLibs/${pair%%:*}/libfindex_scan.so"
done
cargo run --release -p findex-android --bin uniffi-bindgen -- generate \
  --library "$target_dir/aarch64-linux-android/release/libfindex_android.so" \
  --language kotlin --no-format --out-dir "$out/kotlin"
cd "$repo/android"
./gradlew --no-daemon "assemble${variant^}" "lint${variant^}" "test${variant^}UnitTest"
# Gradle signs with the machine's debug key, which is lost with the machine: Android then refuses
# every later update. FINDEX_KEYSTORE (with its password in FINDEX_KEYSTORE_PASSWORD_FILE) is the
# permanent key, alias `findex`.
if [[ $variant == release && -n ${FINDEX_KEYSTORE:-} ]]; then
  "$repo/scripts/sign-release.sh" "app/build/outputs/apk/release/app-release.apk"
elif [[ $variant == release ]]; then
  echo "build-android: FINDEX_KEYSTORE not set: signed with a debug key, not for real devices" >&2
fi
ls -l "app/build/outputs/apk/$variant/"
