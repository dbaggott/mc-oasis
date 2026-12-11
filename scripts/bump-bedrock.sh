#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

# Rewrite every artifacts.lock line that has to move in step with Bedrock to
# its newest build at least 48 hours old, so a release pulled for being broken
# or compromised is never picked up: each line served by GeyserMC's download
# API (Geyser and Floodgate) to that project's newest build, and the
# MCXboxBroadcast extension to its newest GitHub release that isn't a
# prerelease.
#
# The wait is skipped for a Bedrock lockout: GeyserMC's API names a newest
# Bedrock protocol the pinned Geyser jar has no codec for, and Geyser's newest
# build has one. Geyser then moves to that build and MCXboxBroadcast to its
# newest release, whatever their age; Floodgate carries no Bedrock codecs, so
# it keeps the wait. An unreachable or malformed API answer counts as no
# lockout, so an outage never removes the wait, but a jar that can't be
# downloaded or whose codecs read as none fails the run: detection must not
# stop silently. --skip-wait takes the newest build of all three regardless,
# and skips the check.
#
# usage: bump-bedrock.sh [--skip-wait] [--lockout-file <path>]
#
# Prints one line per artifact it changed and nothing when the lock is already
# current. --lockout-file writes the Bedrock version a lockout was found for
# to <path>, and leaves it untouched when there was none. Never moves a line to
# an older build than it already pins, which a run under the 48-hour wait would
# otherwise do after a bump that skipped it.
#
# Jars are read through scripts/cached-fetch.sh, so each is downloaded once per
# cache. $GEYSER_VERSIONS_API replaces the URL of GeyserMC's answer, for
# testing. GitHub's API is called with $GITHUB_TOKEN when it is set: without
# one, a hosted runner shares the anonymous rate limit with every other job on
# its IP.
#
# Needs bash 4.4 or later, curl, jq, unzip and a `sort` that has -V.

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
lock="${repo_root}/artifacts.lock"
api="https://download.geysermc.org/v2/projects"
versions_api="${GEYSER_VERSIONS_API:-https://api.geysermc.org/v2/versions/geyser}"
broadcaster="MCXboxBroadcast/Broadcaster"
broadcaster_downloads="https://github.com/${broadcaster}/releases/download"
broadcaster_asset="MCXboxBroadcastExtension.jar"
min_age_seconds=$((48 * 60 * 60))

skip_wait=false
lockout_file=""
usage() { echo "usage: $0 [--skip-wait] [--lockout-file <path>]" >&2; exit 2; }
while (($#)); do
  case "$1" in
    --skip-wait) skip_wait=true; shift ;;
    --lockout-file) (($# >= 2)) || usage; lockout_file="$2"; shift 2 ;;
    *) usage ;;
  esac
done

get() { curl -fsSL --retry 3 "$1"; }
get_github() {
  local headers=(-H 'Accept: application/vnd.github+json')
  if [[ -n "${GITHUB_TOKEN:-}" ]]; then headers+=(-H "Authorization: Bearer ${GITHUB_TOKEN}"); fi
  curl -fsSL --retry 3 "${headers[@]}" "https://api.github.com/$1"
}

# Prints "<version> <build> <sha256> <time>" for <project>'s newest eligible
# build, searching versions newest first, or nothing if none qualifies. Every
# build is eligible when <skip_wait> is true.
newest_build() {
  local project="$1" skip_wait="$2" versions version builds pick
  versions="$(get "${api}/${project}" | jq -r '.versions[]' | sort -rV)"
  for version in $versions; do
    builds="$(get "${api}/${project}/versions/${version}/builds")"
    pick="$(jq -r --argjson skip_wait "$skip_wait" --argjson min_age "$min_age_seconds" '
      .version as $v
      | [.builds
          | sort_by(.build)[]
          | select(.channel == "default" and .downloads.spigot.sha256 != null)
          | select($skip_wait or (now - (.time | sub("\\.[0-9]+Z$"; "Z") | fromdateiso8601)) >= $min_age)]
      | last // empty
      | "\($v) \(.build) \(.downloads.spigot.sha256) \(.time)"' <<<"$builds")"
    if [[ -n "$pick" ]]; then
      echo "$pick"
      return
    fi
  done
}

# Prints "<build> <sha256> <time>" for MCXboxBroadcast's newest eligible
# release, or nothing if none qualifies; every release is eligible when
# <skip_wait> is true. Its tags are its build numbers, and GitHub gives each
# asset's sha256 as its digest, "sha256:<hex>".
newest_broadcaster_release() {
  local skip_wait="$1"
  get_github "repos/${broadcaster}/releases?per_page=100" \
    | jq -r --arg asset "$broadcaster_asset" --argjson skip_wait "$skip_wait" --argjson min_age "$min_age_seconds" '
      [.[]
        | select((.draft or .prerelease) | not)
        | select(.tag_name | test("^[0-9]+$"))
        | select($skip_wait or (now - (.published_at | fromdateiso8601)) >= $min_age)
        | {build: (.tag_name | tonumber), time: .published_at,
           digest: ([.assets[] | select(.name == $asset) | .digest // empty][0] // "")}
        | select(.digest | test("^sha256:[0-9a-f]{64}$"))]
      | sort_by(.build) | last // empty
      | "\(.build) \(.digest | ltrimstr("sha256:")) \(.time)"'
}

# Whether version string $1 sorts strictly after $2.
newer_than() {
  [[ "$1" != "$2" && "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -n1)" == "$1" ]]
}

# The Bedrock protocol ids the Geyser jar at <url> with <sha256> has codecs
# for, one per line: GameProtocol names each codec it supports as the class
# codec/v<id>/Bedrock_v<id>. Exits the script when the jar can't be read or
# names none, since lockout detection would then stop with no sign of it.
geyser_protocols() {
  local url="$1" sha256="$2" jar protocols
  if ! jar="$("${repo_root}/scripts/cached-fetch.sh" "$url" "$sha256")"; then
    echo "error: lockout detection couldn't run: fetching ${url} failed" >&2
    exit 1
  fi
  protocols="$(unzip -p "$jar" org/geysermc/geyser/network/bedrock/GameProtocol.class \
    | LC_ALL=C grep -ao 'codec/v[0-9]*/Bedrock_v' | tr -dc '0-9\n' | sort -un)" || true
  if [[ -z "$protocols" ]]; then
    echo "error: lockout detection couldn't run: no Bedrock codecs found in ${url}" >&2
    exit 1
  fi
  echo "$protocols"
}

# Looks for a Bedrock lockout. When it finds one that a Geyser build ends, sets
# lockout_version to the Bedrock version and geyser_pick to that build, as
# newest_build prints it.
lockout_version=""
geyser_pick=""
detect_lockout() {
  local answer newest id name geyser_line pinned sha256 url protocols pick version build
  if ! answer="$(get "$versions_api")" \
      || ! newest="$(jq -er '.bedrock.protocol
          | select((.id | type) == "number" and (.name | type) == "string")
          | "\(.id) \(.name)"' <<<"$answer" 2>/dev/null)"; then
    echo "no usable answer from ${versions_api}; keeping the 48-hour wait" >&2
    return
  fi
  read -r id name <<<"$newest"

  geyser_line="$(awk -v prefix="${api}/geyser/" 'index($5, prefix) == 1' "$lock")"
  [[ -n "$geyser_line" ]] || return
  read -r _ _ pinned sha256 url <<<"$geyser_line"
  protocols="$(geyser_protocols "$url" "$sha256")"
  if grep -qx "$id" <<<"$protocols"; then
    return
  fi
  echo "Geyser ${pinned} has no codec for Bedrock ${name} (protocol ${id})" >&2

  pick="$(newest_build geyser true)"
  read -r version build sha256 _ <<<"$pick"
  if [[ -z "$pick" ]] || ! newer_than "${version}-${build}" "$pinned"; then
    echo "no newer Geyser build; keeping the 48-hour wait" >&2
    return
  fi
  protocols="$(geyser_protocols "${api}/geyser/versions/${version}/builds/${build}/downloads/spigot" "$sha256")"
  if ! grep -qx "$id" <<<"$protocols"; then
    echo "Geyser ${version}-${build} has no codec for it either; keeping the 48-hour wait" >&2
    return
  fi
  echo "Geyser ${version}-${build} supports it: taking it and the newest MCXboxBroadcast release without the 48-hour wait" >&2
  lockout_version="$name"
  geyser_pick="$pick"
}

broadcaster_skips_wait="$skip_wait"
if ! $skip_wait; then
  detect_lockout
  if [[ -n "$lockout_version" ]]; then
    broadcaster_skips_wait=true
    if [[ -n "$lockout_file" ]]; then echo "$lockout_version" >"$lockout_file"; fi
  fi
fi

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

while IFS= read -r line || [[ -n "$line" ]]; do
  read -r kind name pinned _ url <<<"$line"
  if [[ "$kind" == \#* ]]; then
    printf '%s\n' "$line" >>"$tmp"
    continue
  fi

  case "${url:-}" in
    "${api}/"*)
      project="${url#"${api}/"}"
      project="${project%%/*}"
      if [[ "$project" == geyser && -n "$geyser_pick" ]]; then
        found="$geyser_pick"
      else
        found="$(newest_build "$project" "$skip_wait")"
      fi
      if [[ -z "$found" ]]; then
        echo "no eligible ${project} build; keeping ${name} ${pinned}" >&2
        printf '%s\n' "$line" >>"$tmp"
        continue
      fi
      read -r version build new_sha time <<<"$found"
      target="${version}-${build}"
      new_url="${api}/${project}/versions/${version}/builds/${build}/downloads/spigot"
      ;;
    "${broadcaster_downloads}/"*)
      found="$(newest_broadcaster_release "$broadcaster_skips_wait")"
      if [[ -z "$found" ]]; then
        echo "no eligible ${broadcaster} release; keeping ${name} ${pinned}" >&2
        printf '%s\n' "$line" >>"$tmp"
        continue
      fi
      read -r target new_sha time <<<"$found"
      new_url="${broadcaster_downloads}/${target}/${broadcaster_asset}"
      ;;
    *)
      printf '%s\n' "$line" >>"$tmp"
      continue
      ;;
  esac
  if ! newer_than "$target" "$pinned"; then
    printf '%s\n' "$line" >>"$tmp"
    continue
  fi

  # Keep the sha256 and url columns where they were: only the version's own
  # field, with its padding, is rebuilt.
  [[ "$line" =~ ^([^[:space:]]+[[:space:]]+[^[:space:]]+[[:space:]]+)[^[:space:]]+([[:space:]]+) ]]
  head="${BASH_REMATCH[1]}"
  width=$(( ${#pinned} + ${#BASH_REMATCH[2]} ))
  (( width >= ${#target} + 2 )) || width=$(( ${#target} + 2 ))
  printf '%s%-*s%s  %s\n' "$head" "$width" "$target" "$new_sha" "$new_url" >>"$tmp"
  echo "${name} ${pinned} -> ${target} (built ${time})"
done <"$lock"

cat "$tmp" >"$lock"
