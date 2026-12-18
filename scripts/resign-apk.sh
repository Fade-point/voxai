#!/bin/sh
# Sign an existing VoxAI APK with your own key.
# The repo keystore (keystore/voxai-sideload.jks, alias voxai,
# password voxai-sideload) is a sideload convenience key. Replace it.
#
# Usage:
#   scripts/resign-apk.sh /path/to/VoxAI.apk /path/to/your.jks your-alias
#
# Create a key:
#   keytool -genkeypair -keystore your.jks -alias your-alias \
#     -keyalg RSA -keysize 2048 -validity 10000
set -eu

if [ "$#" -ne 3 ]; then
    echo "usage: $0 <apk> <keystore> <alias>" >&2
    exit 2
fi

APK=$1
STORE=$2
ALIAS=$3
OUT=${APK%.apk}-resigned.apk
ALIGNED=${APK%.apk}-aligned.apk

if [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/build-tools/35.0.0/apksigner" ]; then
    BT="$ANDROID_HOME/build-tools/35.0.0"
else
    BT=$(ls -d "$HOME"/android-sdk/build-tools/* 2>/dev/null | sort | tail -1)
fi

if [ -z "${BT:-}" ] || [ ! -x "$BT/apksigner" ]; then
    echo "apksigner not found. Set ANDROID_HOME to an SDK with build-tools." >&2
    exit 1
fi

cp "$APK" "$ALIGNED"
"$BT/zipalign" -f -p 4 "$APK" "$ALIGNED"
"$BT/apksigner" sign --ks "$STORE" --ks-key-alias "$ALIAS" --out "$OUT" "$ALIGNED"
"$BT/apksigner" verify --verbose "$OUT"
echo "signed: $OUT"
