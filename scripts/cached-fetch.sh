#!/usr/bin/env bash
set -euo pipefail

# usage: cached-fetch.sh <url> <sha256>
#
# Print the path of a local copy of <url> that has <sha256>, downloading it into
# the cache first unless the cache already holds it from that URL. Exits non-zero
# on a failed download or a sha256 mismatch, adding nothing to the cache.
#
# The cache is a directory of files named by their sha256, so any script that
# pins files by sha256 shares it: $ARTIFACT_CACHE_DIR, or
# ~/.cache/files-by-sha256. The URL each came from is beside it in <sha256>.url:
# a pin whose URL changed is downloaded again, so a version bump that kept the
# old sha256 fails here instead of getting the old file.
#
# Runs anywhere bash, curl and sha256sum (or macOS shasum) exist.

if (($# != 2)); then
  echo "usage: $0 <url> <sha256>" >&2
  exit 2
fi
url="$1"
sha256="$2"

cache_dir="${ARTIFACT_CACHE_DIR:-${XDG_CACHE_HOME:-$HOME/.cache}/files-by-sha256}"
mkdir -p "$cache_dir"
cached="${cache_dir}/${sha256}"
cached_url="${cached}.url"

sha256_of() {
  if command -v sha256sum >/dev/null; then
    sha256sum "$1" | cut -d' ' -f1
  else
    shasum -a 256 "$1" | cut -d' ' -f1
  fi
}

if [[ -f "$cached" && -f "$cached_url" && "$(<"$cached_url")" == "$url" ]] \
  && [[ "$(sha256_of "$cached")" == "$sha256" ]]; then
  echo "cached   ${url}" >&2
  echo "$cached"
  exit 0
fi

echo "fetching ${url}" >&2

tmp_download="$(mktemp "${cache_dir}/.tmp.${sha256}.XXXXXX")"
trap 'rm -f "$tmp_download"' EXIT

curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 \
  --retry 3 --retry-all-errors --output "$tmp_download" "$url"

actual="$(sha256_of "$tmp_download")"
if [[ "$actual" != "$sha256" ]]; then
  echo "error: ${url}: sha256 mismatch" >&2
  echo "  expected ${sha256}" >&2
  echo "  got      ${actual}" >&2
  exit 1
fi

mv -f "$tmp_download" "$cached"
printf '%s\n' "$url" >"$cached_url"
echo "$cached"
