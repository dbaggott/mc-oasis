#!/usr/bin/env bash
# Builds the Java resource pack into <dir>/oasis-pack-<sha1>.zip and prints
# <sha1>. The pack is resourcepack/ plus the assets/ folder of the Dungeons and
# Taverns datapack, which doubles as its resource pack: its chart and key
# models, textures and names. That comes from the zip artifacts.lock pins,
# fetched through scripts/cached-fetch.sh and its cache.
# The site serves it at https://www.oasis-smp.com/assets/oasis-pack-<sha1>.zip,
# and the server image names that URL and SHA-1 (RESOURCE_PACK and
# RESOURCE_PACK_SHA1 in the Dockerfile). Run from anywhere; <dir> is created if
# missing.
#
#   scripts/java-pack.sh <dir>
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "usage: $0 <dir>" >&2
  exit 2
fi

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
read -r sha256 url < <(awk '$1 == "datapack" && $2 == "20-dungeons-and-taverns" { print $4, $5 }' "${repo_root}/artifacts.lock") || true
if [[ -z "${url:-}" ]]; then
  echo "error: artifacts.lock has no 20-dungeons-and-taverns datapack" >&2
  exit 1
fi
dnt="$("${repo_root}/scripts/cached-fetch.sh" "$url" "$sha256")"

staged=""
tree=""
trap 'rm -rf "$staged" "$tree"' EXIT
mkdir -p "$1"
staged="$(mktemp "$1/.oasis-pack.XXXXXX")"
tree="$(mktemp -d)"
cp -R "${repo_root}/resourcepack/." "$tree"

# D&T's assets/ and its credits go in beside the repo's own files. A path both
# have is an error rather than one silently winning.
python3 -I - "$dnt" "$tree" <<'EOF'
import os
import sys
import zipfile

dnt, tree = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dnt) as pack:
    wanted = {
        name: name
        for name in pack.namelist()
        if name.startswith("assets/") and not name.endswith("/")
    }
    if "credits.txt" not in pack.namelist():
        sys.exit(f"error: {dnt} has no credits.txt to carry into the pack")
    wanted["credits.txt"] = "CREDITS-dungeons-and-taverns.txt"
    for name, rel in sorted(wanted.items()):
        parts = rel.split("/")
        if ".." in parts:
            sys.exit(f"error: {dnt} holds an unsafe path: {name}")
        dest = os.path.join(tree, *parts)
        if os.path.exists(dest):
            sys.exit(f"error: resourcepack/{rel} is also in {dnt}")
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as out:
            out.write(pack.read(name))
EOF

"${repo_root}/scripts/build-pack.sh" "$tree" "$staged"
sha1="$(python3 -I -c 'import hashlib, sys; print(hashlib.sha1(open(sys.argv[1], "rb").read()).hexdigest())' "$staged")"
mv "$staged" "$1/oasis-pack-${sha1}.zip"
echo "$sha1"
