#!/bin/sh
# Keep the PKCS12 keystore outside this project. With no password file, apksigner prompts.
set -eu
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Android SDK path required}" "${KEYSTORE:?Set KEYSTORE to the persistent signing key file}"
apk=app/build/outputs/apk/release/app-release-unsigned.apk
tools="$ANDROID_HOME/build-tools/${BUILD_TOOLS:-37.0.0}"
out=Gecklip.apk
"$tools/zipalign" -c -P 16 4 "$apk"
set -- --ks "$KEYSTORE" --ks-key-alias "${KEY_ALIAS:-browser}"
if [ -n "${PASSWORD_FILE:-}" ]; then set -- "$@" --ks-pass "file:$PASSWORD_FILE"; fi
"$tools/apksigner" sign "$@" --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --out "$out" "$apk"
python3 checks/apk.py "$out" release
