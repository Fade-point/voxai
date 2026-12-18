#!/bin/sh
  # Sign a VoxAI APK with the release key supplied by the environment.
  # The keystore is not stored in git.
  #
  # Required:
  #   VOXAI_KEYSTORE_PATH
  #   VOXAI_KEYSTORE_PASSWORD
  #   VOXAI_KEY_ALIAS
  #   VOXAI_KEY_PASSWORD
  #
  # Usage:
  #   scripts/resign-apk.sh /path/to/app.apk
  set -eu
  
  if [ "$#" -ne 1 ]; then
      echo "usage: $0 <apk>" >&2
      echo "Set VOXAI_KEYSTORE_PATH, VOXAI_KEYSTORE_PASSWORD, VOXAI_KEY_ALIAS, and VOXAI_KEY_PASSWORD." >&2
      exit 2
  fi
  
  missing=""
  for var in VOXAI_KEYSTORE_PATH VOXAI_KEYSTORE_PASSWORD VOXAI_KEY_ALIAS VOXAI_KEY_PASSWORD; do
      eval "val=\${$var-}"
      if [ -z "$val" ]; then
          missing="$missing $var"
      fi
  done
  if [ -n "$missing" ]; then
      echo "Missing signing environment:$missing" >&2
      exit 1
  fi
  if [ ! -f "$VOXAI_KEYSTORE_PATH" ]; then
      echo "VOXAI_KEYSTORE_PATH is not a file" >&2
      exit 1
  fi
  
  APK=$1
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
  "$BT/apksigner" sign \
      --ks "$VOXAI_KEYSTORE_PATH" \
      --ks-key-alias "$VOXAI_KEY_ALIAS" \
      --ks-pass env:VOXAI_KEYSTORE_PASSWORD \
      --key-pass env:VOXAI_KEY_PASSWORD \
      --out "$OUT" \
      "$ALIGNED"
  "$BT/apksigner" verify --verbose "$OUT"
  echo "signed: $OUT"
  