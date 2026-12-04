#!/usr/bin/env bash
set -euo pipefail

# Build the image from this checkout and run it as a test server other devices
# on the local network can join: no allowlist, the resource pack served from
# this machine, and the given players made ops and put in LuckPerms groups.
# The world lives on a Docker volume, so it survives restarts; the seed applies
# only when that volume's world is first generated. Ends attached to the
# server console: type `stop` to shut it down. The resource pack is served
# only while the script runs.
#
# Usage: scripts/run-local.sh [options]
#   --seed <seed>          world seed for a new world; production's is `seed` in
#                          dbaggott/infrastructure's apps/mc-oasis/terraform.tfvars.
#                          Without it a new world gets a random seed.
#   --op <player>          make the player an op; repeatable
#   --group <group>=<player>  put the player in a LuckPerms group from
#                          plugins/LuckPerms/yaml-storage/groups/; repeatable
#   --volume <name>        Docker volume holding the world (default mc-oasis-local)
#   --memory <size>        server heap (default 4G; production runs 6G)
#   --lan-ip <address>     this machine's LAN address (default: en0's, then en1's)
#
# Example, an owner on a world on production's seed:
#   scripts/run-local.sh --seed <seed> --op <you> --group owner=<you>

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
image=mc-oasis:local
name=mc-oasis-local
pack_port=8000
startup_deadline_seconds=900

usage() {
  sed -n '/^# Usage:/,/^$/p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

player_pattern='^[A-Za-z0-9_.]{1,17}$'
seed=""
volume=mc-oasis-local
memory=4G
lan_ip=""
ops=()
memberships=()
while (($#)); do
  [[ $# -ge 2 ]] || usage
  case "$1" in
    --seed) seed="$2" ;;
    --op) ops+=("$2") ;;
    --group) memberships+=("$2") ;;
    --volume) volume="$2" ;;
    --memory) memory="$2" ;;
    --lan-ip) lan_ip="$2" ;;
    *) usage ;;
  esac
  shift 2
done

if [[ -n "$seed" && ! "$seed" =~ ^-?[0-9]{1,19}$ ]]; then
  echo "error: --seed must be a signed 64-bit integer" >&2
  exit 2
fi
for player in "${ops[@]+"${ops[@]}"}"; do
  if [[ ! "$player" =~ $player_pattern ]]; then
    echo "error: --op ${player} isn't a player name" >&2
    exit 2
  fi
done
for membership in "${memberships[@]+"${memberships[@]}"}"; do
  group="${membership%%=*}"
  player="${membership#*=}"
  if [[ "$membership" != *=* || ! "$player" =~ $player_pattern ]]; then
    echo "error: --group takes <group>=<player>, not ${membership}" >&2
    exit 2
  fi
  if [[ ! -f "${repo_root}/plugins/LuckPerms/yaml-storage/groups/${group}.yml" ]]; then
    echo "error: no LuckPerms group ${group} in plugins/LuckPerms/yaml-storage/groups/" >&2
    exit 2
  fi
done
if [[ -z "$lan_ip" ]]; then
  lan_ip="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || true)"
fi
if [[ -z "$lan_ip" ]]; then
  echo "error: couldn't find this machine's LAN address; pass --lan-ip" >&2
  exit 2
fi
if [[ -n "$(docker ps --all --quiet --filter "name=^${name}$")" ]]; then
  echo "error: a container named ${name} already exists; stop or remove it first" >&2
  exit 1
fi

"${repo_root}/scripts/fetch-artifacts.sh"
pack_sha1="$("${repo_root}/scripts/java-pack.sh" "${repo_root}/build/resourcepack")"
docker build --platform linux/arm64 --build-arg RESOURCE_PACK_SHA1="$pack_sha1" \
  --tag "$image" "$repo_root"

python3 -m http.server --directory "${repo_root}/build/resourcepack" "$pack_port" >/dev/null 2>&1 &
pack_server=$!
logs_follower=""
cleanup() {
  kill "$pack_server" ${logs_follower:+"$logs_follower"} 2>/dev/null || true
}
trap cleanup EXIT

ops_list="$(IFS=,; echo "${ops[*]+"${ops[*]}"}")"
docker run --detach --interactive --tty --rm --name "$name" \
  --publish 25565:25565 --publish 19132:19132/udp --publish 19132:19132/tcp \
  --publish 24454:24454/udp --publish 8080:8080 \
  --volume "${volume}:/data" \
  --env ENABLE_WHITELIST=false --env ENFORCE_WHITELIST=false \
  --env OPS="$ops_list" \
  --env MEMORY="$memory" \
  ${seed:+--env SEED="$seed"} \
  --env RESOURCE_PACK="http://${lan_ip}:${pack_port}/oasis-pack-${pack_sha1}.zip" \
  "$image" >/dev/null

docker logs --follow "$name" &
logs_follower=$!
deadline=$((SECONDS + startup_deadline_seconds))
until grep --quiet --fixed-strings 'Done (' <<<"$(docker logs "$name" 2>&1)"; do
  if [[ "$(docker inspect --format '{{.State.Running}}' "$name" 2>/dev/null)" != true ]]; then
    echo "error: the server exited before it finished starting" >&2
    exit 1
  fi
  if ((SECONDS >= deadline)); then
    echo "error: the server didn't finish starting within ${startup_deadline_seconds}s; it's still running as ${name}" >&2
    exit 1
  fi
  sleep 2
done
kill "$logs_follower" 2>/dev/null || true
logs_follower=""

for membership in "${memberships[@]+"${memberships[@]}"}"; do
  docker exec "$name" rcon-cli lp user "${membership#*=}" parent add "${membership%%=*}"
done

cat <<EOF

Server is up. Java: ${lan_ip}:25565. Resource pack served from this machine on port ${pack_port}.
Bedrock players also need advertise-addresses set (README, "Building locally").
Attaching to the console: type 'stop' to shut down.

EOF
docker attach "$name"
