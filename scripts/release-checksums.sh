#!/usr/bin/env bash
# Generate or verify SHA256SUMS for VoxAI release APKs.
#
# Checksums are repo-root relative when the APK lives inside the repository,
# so `sha256sum -c` is run from the repository root.
#
# Usage:
#   scripts/release-checksums.sh generate [apk ...]
#   scripts/release-checksums.sh verify [SHA256SUMS]
#
# generate with no paths hashes every APK in app/build/outputs/apk/release/
# and writes SHA256SUMS at the repository root.
#
# The published 1.1.0 sideload APK (not stored in git) is:
#   47720691 bytes
#   ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SUMS="${ROOT}/SHA256SUMS"

usage() {
  echo "usage: $0 generate [apk ...]" >&2
  echo "       $0 verify [SHA256SUMS]" >&2
  exit 2
}

if [[ $# -lt 1 ]]; then
  usage
fi

rel_path() {
  local apk="$1"
  if [[ "${apk}" == "${ROOT}/"* ]]; then
    printf '%s\n' "${apk#"${ROOT}/"}"
  else
    printf '%s\n' "${apk}"
  fi
}

MODE="$1"
shift

case "${MODE}" in
  generate)
    files=("$@")
    if [[ ${#files[@]} -eq 0 ]]; then
      shopt -s nullglob
      files=("${ROOT}"/app/build/outputs/apk/release/*.apk)
      shopt -u nullglob
    fi
    if [[ ${#files[@]} -eq 0 ]]; then
      echo "No release APKs found. Pass paths, or run ./gradlew assembleRelease first." >&2
      exit 1
    fi
    tmp="$(mktemp)"
    trap 'rm -f "${tmp}"' EXIT
    for apk in "${files[@]}"; do
      if [[ ! -f "${apk}" ]]; then
        echo "Not a file: ${apk}" >&2
        exit 1
      fi
      hash="$(sha256sum "${apk}" | awk '{print $1}')"
      bytes="$(stat -c '%s' "${apk}")"
      rel="$(rel_path "${apk}")"
      printf '%s  %s\n' "${hash}" "${rel}" >> "${tmp}"
      printf '%s  %s bytes  %s\n' "${rel}" "${bytes}" "${hash}"
    done
    sort -k2 "${tmp}" > "${SUMS}"
    echo "Wrote ${SUMS}"
    ;;
  verify)
    file="${1:-${SUMS}}"
    if [[ ! -f "${file}" ]]; then
      echo "Missing checksum file: ${file}" >&2
      exit 1
    fi
    (
      cd "${ROOT}"
      sha256sum --strict -c "${file}"
    )
    ;;
  *)
    usage
    ;;
esac
