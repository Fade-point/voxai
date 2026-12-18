#!/usr/bin/env bash
# Generate or verify SHA256SUMS.txt for Obtainium release APKs.
#
# Release asset names:
#   VoxAI-v<MAJOR>.<MINOR>.<PATCH>-arm64-v8a.apk
#   SHA256SUMS.txt
#
# The checksum file uses the usual two-space sha256sum layout and lists the
# APK basename, so it can sit beside the APK in a GitHub Release.
#
# Usage:
#   scripts/release-checksums.sh generate [apk ...]
#   scripts/release-checksums.sh verify [SHA256SUMS.txt]
#
# generate with no paths hashes app/build/outputs/apk/release/*.apk.
# A file that is not already named VoxAI-v<version>-arm64-v8a.apk is copied
# to output/ under that name, using VERSION_NAME from version.properties.
# Both the APK and SHA256SUMS.txt are written under output/ (gitignored).
#
# The audited 1.1.0 APK (not stored in git) is 47720691 bytes,
# SHA-256 ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${ROOT}/output"
SUMS_NAME="SHA256SUMS.txt"
ASSET_RE='^VoxAI-v[0-9]+\.[0-9]+\.[0-9]+-arm64-v8a\.apk$'

usage() {
  echo "usage: $0 generate [apk ...]" >&2
  echo "       $0 verify [SHA256SUMS.txt]" >&2
  exit 2
}

version_name() {
  local line name
  line="$(grep -E '^VERSION_NAME=' "${ROOT}/version.properties")"
  name="${line#VERSION_NAME=}"
  name="${name//$'\r'/}"
  if [[ ! "${name}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "VERSION_NAME is not MAJOR.MINOR.PATCH" >&2
    exit 1
  fi
  printf '%s\n' "${name}"
}

asset_name_for() {
  local base
  base="$(basename "$1")"
  if [[ "${base}" =~ ${ASSET_RE} ]]; then
    printf '%s\n' "${base}"
    return
  fi
  printf 'VoxAI-v%s-arm64-v8a.apk\n' "$(version_name)"
}

if [[ $# -lt 1 ]]; then
  usage
fi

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
    mkdir -p "${OUT_DIR}"
    tmp="$(mktemp)"
    trap 'rm -f "${tmp}"' EXIT
    declare -A seen=()
    for apk in "${files[@]}"; do
      if [[ ! -f "${apk}" ]]; then
        echo "Not a file: ${apk}" >&2
        exit 1
      fi
      name="$(asset_name_for "${apk}")"
      if [[ -n "${seen[${name}]:-}" ]]; then
        echo "Two APKs map to ${name}. Name each release file VoxAI-v<version>-arm64-v8a.apk." >&2
        exit 1
      fi
      seen["${name}"]=1
      dest="${OUT_DIR}/${name}"
      if [[ "$(readlink -f "${apk}")" != "$(readlink -f "${dest}")" ]]; then
        cp -f "${apk}" "${dest}"
      fi
      hash="$(sha256sum "${dest}" | awk '{print $1}')"
      bytes="$(stat -c '%s' "${dest}")"
      printf '%s  %s\n' "${hash}" "${name}" >> "${tmp}"
      printf '%s  %s bytes  %s\n' "${name}" "${bytes}" "${hash}"
    done
    sort -k2 "${tmp}" > "${OUT_DIR}/${SUMS_NAME}"
    echo "Wrote ${OUT_DIR}/${SUMS_NAME}"
    ;;
  verify)
    file="${1:-${OUT_DIR}/${SUMS_NAME}}"
    if [[ ! -f "${file}" ]]; then
      echo "Missing checksum file: ${file}" >&2
      exit 1
    fi
    dir="$(cd "$(dirname "${file}")" && pwd)"
    base="$(basename "${file}")"
    (
      cd "${dir}"
      sha256sum --strict -c "${base}"
    )
    ;;
  *)
    usage
    ;;
esac
