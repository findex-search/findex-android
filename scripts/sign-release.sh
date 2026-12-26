#!/usr/bin/env bash
# Signs an APK in place with the permanent key, replacing the debug signature.
# Needs ANDROID_HOME, JAVA_HOME, FINDEX_KEYSTORE and FINDEX_KEYSTORE_PASSWORD_FILE.
# Usage: scripts/sign-release.sh <apk>
set -euo pipefail
apk=${1:?usage: sign-release.sh <apk>}
: "${ANDROID_HOME:?}" "${JAVA_HOME:?}" "${FINDEX_KEYSTORE:?}" "${FINDEX_KEYSTORE_PASSWORD_FILE:?}"
apksigner=$(printf '%s\n' "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -n 1)
"$apksigner" sign --ks "$FINDEX_KEYSTORE" --ks-key-alias findex \
  --ks-pass "file:$FINDEX_KEYSTORE_PASSWORD_FILE" "$apk"
"$apksigner" verify --print-certs "$apk"
