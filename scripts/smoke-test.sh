#!/usr/bin/env bash
set -euo pipefail

# Start the built image against a throwaway world and check that it comes up,
# enables every plugin, Geyser extension and datapack the image carries,
# applies the settings the repo owns, answers RCON and stops cleanly. Uses no
# real player data: the allowlist is left empty.
#
# Usage: scripts/smoke-test.sh <image>

image="${1:?usage: scripts/smoke-test.sh <image>}"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
name="mc-oasis-smoke-$$"
# The same image with none of the repo's server configs, for the config files
# the server writes on its own: every key it knows, at its defaults.
reference_name="${name}-reference"
startup_deadline_seconds=600
stop_timeout_seconds=120

cleanup() { docker rm --force --volumes "$name" "$reference_name" >/dev/null 2>&1 || true; }
trap cleanup EXIT

# Smaller heap than production so the test fits any CI runner. The capability
# and privilege flags are the ones the server runs with (mc-oasis-run in
# dbaggott/infrastructure's apps/mc-oasis/bootstrap). OasisSessions gets a
# schedule URL nothing answers, so it starts with every fetch failing and the
# test leaves the real schedule alone.
docker run --detach --name "$name" --env MEMORY=2G \
  --env OASIS_SCHEDULE_URL=http://127.0.0.1:9/schedule \
  --cap-drop ALL --cap-add CHOWN --cap-add SETUID --cap-add SETGID \
  --security-opt no-new-privileges \
  "$image" >/dev/null
# Started alongside, so its start overlaps the main one's. The image copies
# nothing from a COPY_CONFIG_SRC that doesn't exist. A flat world, since only
# its configs are read, so generating it takes little CPU from the main start.
echo "starting server"
docker run --detach --name "$reference_name" --env MEMORY=2G \
  --env COPY_CONFIG_SRC=/nonexistent --env LEVEL_TYPE=minecraft:flat \
  --cap-drop ALL --cap-add CHOWN --cap-add SETUID --cap-add SETGID \
  --security-opt no-new-privileges \
  "$image" >/dev/null

echo "waiting for the server to finish starting"
started=$SECONDS
deadline=$((SECONDS + startup_deadline_seconds))
until grep --quiet --fixed-strings 'Done (' <<<"$(docker logs "$name" 2>&1)"; do
  if [[ "$(docker inspect --format '{{.State.Running}}' "$name")" != true ]]; then
    docker logs "$name" 2>&1 | tail -n 100
    echo "error: the container exited before the server finished starting" >&2
    exit 1
  fi
  if ((SECONDS >= deadline)); then
    docker logs "$name" 2>&1 | tail -n 100
    echo "error: no 'Done (' within ${startup_deadline_seconds}s" >&2
    exit 1
  fi
  sleep 2
done
echo "server started in $((SECONDS - started))s"

# A plugin that throws while enabling is disabled, and a datapack file that
# won't parse (an advancement, a function, a loot table) is skipped, and either
# way the server carries on to "Done". Both show only in the log, at ERROR, and
# a healthy start logs nothing at that level.
logs="$(docker logs "$name" 2>&1)"
if grep --quiet --fixed-strings ' ERROR]: ' <<<"$logs"; then
  grep --after-context=3 --fixed-strings ' ERROR]: ' <<<"$logs" | head -n 60 || true
  echo "error: the server logged errors while starting" >&2
  exit 1
fi
# TAB reports a config.yml or groups.yml it can't read, or a key missing from
# one, at INFO, and runs on its defaults.
if grep --quiet --extended-regexp '\[TAB\] \[(WARN|ERROR)\]' <<<"$logs"; then
  grep --extended-regexp '\[TAB\] \[(WARN|ERROR)\]' <<<"$logs" | head -n 20 || true
  echo "error: TAB reported problems with its config" >&2
  exit 1
fi
# The plugins in artifacts.lock, and the repo's own by the name in each
# plugin-src/*/plugin.yml.
failed=()
while read -r plugin; do
  if ! grep --quiet --fixed-strings "Enabling ${plugin} v" <<<"$logs" \
    || grep --quiet --fixed-strings "Error occurred while enabling ${plugin} " <<<"$logs"; then
    failed+=("$plugin")
  fi
done < <(
  while read -r kind plugin _ || [[ -n "${kind:-}" ]]; do
    if [[ "${kind:-}" == plugin ]]; then echo "$plugin"; fi
  done <"${repo_root}/artifacts.lock"
  for descriptor in "${repo_root}"/plugin-src/*/plugin.yml; do
    if [[ -f "$descriptor" ]]; then sed -n 's/^name: *//p' "$descriptor"; fi
  done
)
if ((${#failed[@]} > 0)); then
  grep --extended-regexp --after-context=5 'ERROR\]|Error occurred while enabling' <<<"$logs" | head -n 60 || true
  echo "error: did not enable: ${failed[*]}" >&2
  exit 1
fi
echo "every plugin in artifacts.lock and plugin-src enabled"

# The agent prints this once it has rewritten the class. A Paper build whose
# class it no longer recognises loads unchanged, and starts without errors.
if ! grep --quiet --fixed-strings '[HookDupeAgent] Tripwire hook duping restored' <<<"$logs"; then
  grep --fixed-strings '[HookDupeAgent]' <<<"$logs" || true
  echo "error: the hook dupe agent didn't patch TripWireHookBlock" >&2
  exit 1
fi
echo "tripwire hook duping restored"

# OasisSpawn leaves the throwaway world's spawn alone: its random seed isn't the
# one plugins/OasisSpawn/spawn.schem was captured in. The paste itself takes
# that seed, which a public test can't have.
if ! grep --quiet --fixed-strings "[OasisSpawn] Not pasting spawn: the world's seed isn't" <<<"$logs"; then
  grep --fixed-strings '[OasisSpawn]' <<<"$logs" || true
  echo "error: OasisSpawn didn't skip the throwaway world for its seed" >&2
  exit 1
fi
echo "OasisSpawn skipped the throwaway world's spawn"

# scripts/seed-ores.sh gave the new world's ores seeds of their own, which the
# server loaded: the Paper world defaults it saved hold exactly the ore
# features the script names, each with the seed kept in the world's folder.
ore_seeds_file=/data/world/ore-seeds.yml
# Every `minecraft:<feature>: <seed>` line under feature-seeds in a file.
feature_seed_lines() {
  docker exec --user 1000 "$name" cat "$1" \
    | sed -n '/^feature-seeds:$/,/^[^ ]/p' \
    | grep --extended-regexp '^    minecraft:[a-z0-9_/]+: -?[0-9]+$' | sed 's/^ *//' | LC_ALL=C sort || true
}
expected_ore_features="$(sed -n '/^ore_features=($/,/^)$/p' "${repo_root}/scripts/seed-ores.sh" \
  | sed '1d;$d' | tr ' ' '\n' | sed '/^$/d;s/^/minecraft:/' | LC_ALL=C sort)"
initial_ore_seeds="$(feature_seed_lines "$ore_seeds_file")"
if [[ -z "$expected_ore_features" || "$(cut -d: -f1-2 <<<"$initial_ore_seeds")" != "$expected_ore_features" ]]; then
  diff <(echo "$expected_ore_features") <(cut -d: -f1-2 <<<"$initial_ore_seeds") || true
  echo "error: ${ore_seeds_file} doesn't seed exactly the ore features scripts/seed-ores.sh names" >&2
  exit 1
fi
if [[ "$(feature_seed_lines /data/config/paper-world-defaults.yml)" != "$initial_ore_seeds" ]]; then
  echo "error: the Paper world defaults the server saved don't hold the seeds in ${ore_seeds_file}" >&2
  exit 1
fi
echo "the new world's ores have seeds of their own"

# Geyser takes Bedrock players over NetherNet, with its own signaling on the
# Bedrock port, from the Dockerfile's -DgeyserTransport rather than its config:
# checked again below after a restart with `raknet` in the config. Geyser logs
# its transport and listeners before its own "Done (", which can come after the
# server's. Takes the time the server was started, or "" for its first start.
check_geyser_nethernet() {
  local since="$1" geyser_logs problem="" deadline=$((SECONDS + startup_deadline_seconds))
  until geyser_logs="$(docker logs ${since:+--since "$since"} "$name" 2>&1)" \
      && grep --quiet --fixed-strings '[Geyser-Spigot] Done (' <<<"$geyser_logs"; do
    if [[ "$(docker inspect --format '{{.State.Running}}' "$name")" != true ]] || ((SECONDS >= deadline)); then
      problem="Geyser didn't finish starting"
      break
    fi
    sleep 2
  done
  if [[ -z "$problem" ]]; then
    if grep --quiet --fixed-strings 'NetherNet support is NOT enabled' <<<"$geyser_logs"; then
      problem="Geyser started without NetherNet"
    elif ! grep --quiet --fixed-strings '[Geyser-Spigot] Transport set from system property: nethernet' <<<"$geyser_logs"; then
      problem="Geyser didn't take its transport from -DgeyserTransport=nethernet"
    elif ! grep --quiet --fixed-strings '[Geyser-Spigot] Built-in signaling started on http://0.0.0.0:19132' <<<"$geyser_logs"; then
      problem="Geyser's built-in signaling didn't start on port 19132"
    fi
  fi
  if [[ -n "$problem" ]]; then
    grep --fixed-strings '[Geyser-Spigot]' <<<"$geyser_logs" | tail -n 30 || true
    echo "error: ${problem}" >&2
    return 1
  fi
}
check_geyser_nethernet "" || exit 1
echo "Geyser on NetherNet with built-in signaling"

# OasisVoice made the voice chat groups, and gave the voice page a way to join
# them. Simple Voice Chat starts its voice server after the plugins enable,
# and the groups are made then.
deadline=$((SECONDS + 60))
until voice_logs="$(docker logs "$name" 2>&1)" \
    && grep --quiet --fixed-strings '[OasisVoice] Created the voice group Group VC' <<<"$voice_logs" \
    && grep --quiet --fixed-strings '[OasisVoice] Created the voice group Staff VC' <<<"$voice_logs" \
    && grep --quiet --fixed-strings '[OasisVoice] The voice page can join and leave voice groups' <<<"$voice_logs"; do
  if [[ "$(docker inspect --format '{{.State.Running}}' "$name")" != true ]] || ((SECONDS >= deadline)); then
    docker logs "$name" 2>&1 | grep --after-context=10 --fixed-strings 'OasisVoice' | tail -n 60 || true
    echo "error: OasisVoice didn't create both voice chat groups and make them joinable from the voice page within 60s of 'Done ('" >&2
    exit 1
  fi
  sleep 2
done
echo "voice chat groups created, and joinable from the voice page"

# rcon-cli authenticates with the password the image generated at start, so
# this also proves nothing has to supply one. It has to run as the server's own
# user (uid 1000), as it does on the host, which runs the container with the
# same dropped capabilities.
# Retried because one call right after "Done (" was refused in CI, cause
# unknown; the answer reports any wait so a recurrence shows in a passing run.
rcon() { docker exec --user 1000 "$name" rcon-cli "$@"; }
rcon_start=$SECONDS
rcon_tries=1
deadline=$((SECONDS + 60))
until rcon list >/dev/null 2>&1; do
  if [[ "$(docker inspect --format '{{.State.Running}}' "$name")" != true ]]; then
    docker logs "$name" 2>&1 | tail -n 100
    echo "error: the container exited before rcon answered" >&2
    exit 1
  fi
  if ((SECONDS >= deadline)); then
    docker logs "$name" 2>&1 | tail -n 100
    rcon list >/dev/null || true
    echo "error: rcon didn't answer within 60s of 'Done ('" >&2
    exit 1
  fi
  sleep 2
  rcon_tries=$((rcon_tries + 1))
done
if ((rcon_tries > 1)); then
  echo "rcon answered on try ${rcon_tries}, after $((SECONDS - rcon_start))s"
else
  echo "rcon answered"
fi

# The image copies ICON in only if it is already a 64x64 PNG, and otherwise
# converts it, so check that what the server serves is the repo's file as is.
if ! docker exec --user 1000 "$name" cmp --quiet /server-icon.png /data/server-icon.png; then
  echo "error: /data/server-icon.png is not the image's /server-icon.png" >&2
  exit 1
fi
echo "server icon in place"

# The repo's server configs, data/ at its paths under /data, by every setting
# in them read back from the file the server saved after loading it. The
# server keeps a key it doesn't know, so each key also has to be one the
# reference server wrote. Each file has to be nested maps of `key: value` at
# two-space indents, which is all this reads.
deadline=$((SECONDS + startup_deadline_seconds))
until grep --quiet --fixed-strings 'INFO]: Done (' <<<"$(docker logs "$reference_name" 2>&1)"; do
  if [[ "$(docker inspect --format '{{.State.Running}}' "$reference_name")" != true ]] || ((SECONDS >= deadline)); then
    docker logs "$reference_name" 2>&1 | tail -n 100
    echo "error: the reference server didn't finish starting" >&2
    exit 1
  fi
  sleep 2
done
echo "reference server started"
# Every setting in a YAML file of nested maps of `key: value` at two-space
# indents, as a yaml-path and its value, a tab between; fails on anything else.
yaml_settings() {
awk '
    /^[[:space:]]*(#|$)/ { next }
    /^( {2})*- / {
      depth = (match($0, /[^ ]/) - 1) / 2
      val = $0; sub(/^ *- */, "", val)
      idx = list_idx[depth]++
      path = "$"
      for (i = 0; i < depth; i++) path = path "[\x27" keys[i] "\x27]"
      print path "[" idx "]\t" val
      next
    }
    !/^( {2})*[A-Za-z0-9_-]+:( .*)?$/ { exit 1 }
    {
      depth = (match($0, /[^ ]/) - 1) / 2
      delete list_idx[depth + 1]
      key = $0; sub(/^ */, "", key); sub(/:.*/, "", key)
      value = $0; sub(/^[^:]*: */, "", value)
      keys[depth] = key
      if (value == "") next
      path = "$"
      for (i = 0; i <= depth; i++) path = path "[\x27" keys[i] "\x27]"
      print path "\t" value
    }' "$1"
}
# Every setting in the repo's YAML files under a directory, as the file's path
# under /data, a yaml-path and its value, tabs between.
repo_settings() {
  local dir="$1" under="$2" file settings
  while read -r file; do
    if ! settings="$(yaml_settings "${repo_root}/${dir}/${file}")"; then
      echo "error: ${dir}/${file} isn't nested 'key: value' maps at two-space indents" >&2
      return 1
    fi
    if [[ -n "$settings" ]]; then
      awk -v file="${under}${file}" '{ print file "\t" $0 }' <<<"$settings"
    fi
  done < <(cd "${repo_root}/${dir}" && find . -type f -name '*.yml' | sed 's|^\./||' | LC_ALL=C sort)
}
setting_count() {
  if [[ -z "$1" ]]; then echo 0; else wc -l <<<"$1" | tr -d ' '; fi
}
# Checks repo_settings against the files under a container's /data: that each
# path holds its value, or with `known`, only that the path is there. Each
# lookup starts a JVM, so they run in parallel, and each is compared where it
# ran. Prints every failure, and fails on one or on a setting left unchecked.
# Without UsePerfData, so parallel JVMs can't collide on a perf file and print
# a warning where the value should be.
check_settings() {
  local container="$1" mode="$2" settings="$3"
  if [[ -z "$settings" ]]; then return 0; fi
  # shellcheck disable=SC2016 # expanded by the container's bash
  docker exec --interactive --user 1000 --env MC_IMAGE_HELPER_OPTS=-XX:-UsePerfData "$container" bash -c '
    mode="$1" expected="$2" results="$(mktemp -d)" n=0
    while IFS="$(printf "\t")" read -r file path value; do
      n=$((n + 1))
      {
        if live="$(mc-image-helper yaml-path --file "/data/${file}" "$path" 2>"${results}/${n}.stderr")"; then
          :
        elif grep --quiet PathNotFoundException "${results}/${n}.stderr"; then
          live="(missing)"
        else
          unset live
          echo "error: looking up ${file} ${path} failed: $(sed --quiet "s/\x1b\[[0-9;]*m//g; /Exception/{p;q}" "${results}/${n}.stderr")"
        fi
        if [[ "$mode" == known ]]; then
          if [[ "$live" == "(missing)" ]]; then echo "error: ${file} ${path} isn'\''t a setting the server knows"; fi
        elif [[ -n "${live+set}" && "$live" != "$value" ]]; then
          echo "error: ${file} ${path} is ${live}, not ${value}"
        fi
      } >"${results}/${n}.partial" && mv "${results}/${n}.partial" "${results}/${n}" &
      while (($(jobs -pr | wc -l) >= $(nproc))); do wait -n; done
    done
    wait
    failed=0
    for ((i = 1; i <= expected; i++)); do
      if [[ ! -e "${results}/${i}" ]]; then
        echo "error: setting ${i} of ${expected} was never checked"
        failed=1
      elif [[ -s "${results}/${i}" ]]; then
        cat "${results}/${i}"
        failed=1
      fi
    done
    rm -r "$results"
    exit "$failed"' _ "$mode" "$(setting_count "$settings")" <<<"$settings" >&2
}

settings="$(repo_settings data "")" || exit 1
known_settings="$(sed -E $'s/\\[[0-9]+\\]\t[^\t]*$/\t/' <<<"$settings" | uniq)"
check_settings "$reference_name" known "$known_settings" &
known_check=$!
check_settings "$name" value "$settings" || exit 1
wait "$known_check" || exit 1
docker rm --force --volumes "$reference_name" >/dev/null
echo "$(setting_count "$settings") config settings in place"

# The repo's plugin .properties files, by every `key=value` in them found as
# the same line in the file the plugin is running with.
properties_settings=0
while read -r file; do
  live="$(docker exec --user 1000 "$name" cat "/data/plugins/${file}")"
  while read -r line; do
    if ! grep --quiet --line-regexp --fixed-strings --regexp="$line" <<<"$live"; then
      echo "error: plugins/${file} doesn't have ${line}" >&2
      exit 1
    fi
    properties_settings=$((properties_settings + 1))
  done < <(grep --invert-match --extended-regexp '^[[:space:]]*(#|$)' "${repo_root}/plugins/${file}")
done < <(cd "${repo_root}/plugins" && find . -type f -name '*.properties' | sed 's|^\./||' | LC_ALL=C sort)
echo "${properties_settings} plugin properties in place"

# The repo's LibertyBans settings, each read back from the file LibertyBans
# rewrote on loading it. The repo's files leave keys out, so LibertyBans
# rewrites each one in full, keeping the keys it knows and dropping any other.
settings="$(repo_settings plugins/LibertyBans plugins/LibertyBans/)" || exit 1
check_settings "$name" value "$settings" || exit 1
echo "$(setting_count "$settings") LibertyBans settings in place"
if ! grep --quiet --fixed-strings 'ExemptionLuckPermsAddon] LuckPerms detected and hooked' <<<"$logs"; then
  echo "error: LibertyBans' LuckPerms exemption add-on didn't hook into LuckPerms" >&2
  exit 1
fi
echo "LibertyBans exempts staff by LuckPerms group weight"

# The repo's Graves settings, each read back from the files Graves is running
# with. Graves never rewrites them, but on a config-version older than its
# jar's it moves the whole folder aside and writes its own defaults there,
# under which anyone can open a grave.
settings="$(repo_settings plugins/Graves plugins/Graves/)" || exit 1
check_settings "$name" value "$settings" || exit 1
if grep --quiet --fixed-strings '[Graves] Warning: Outdated config detected' <<<"$(docker logs "$name" 2>&1)"; then
  echo "error: Graves moved the repo's config aside as outdated" >&2
  exit 1
fi
echo "$(setting_count "$settings") Graves settings in place"

# The repo's NBTAPI settings, read back from the file it's running with.
settings="$(repo_settings plugins/NBTAPI plugins/NBTAPI/)" || exit 1
check_settings "$name" value "$settings" || exit 1
echo "$(setting_count "$settings") NBTAPI settings in place"

# The repo's Prism settings, read back from the file Prism rewrote on loading
# it. Prism keeps the keys it knows and drops any other, so a mistyped key
# shows as its default, or as missing.
if ! docker exec --interactive --user 1000 "$name" \
  python3 - /plugins/prism/prism.conf /data/plugins/prism/prism.conf \
  <"${repo_root}/scripts/hocon-settings-match.py"; then
  echo "error: Prism isn't running with the repo's plugins/prism/prism.conf" >&2
  exit 1
fi
echo "Prism settings in place"

# The Geyser extensions in artifacts.lock started, each by the lines its own
# code logs: Geyser reports an extension enabled before the extension's own
# start, which can still fail. They start after the server's "Done (", past the
# ERROR check above, so the log is read again until each one is past loading
# its config or has failed, and then has to hold no WARN or ERROR line of its
# own: MCXboxBroadcast logs its errors at WARN. Past that point MCXboxBroadcast
# only waits for a sign-in, which the smoke test has no account for, so nothing
# here depends on reaching Xbox Live.
while read -r kind extension _ || [[ -n "${kind:-}" ]]; do
  [[ "${kind:-}" == extension ]] || continue
  case "$extension" in
    mcxboxbroadcast)
      start_line='[mcxboxbroadcast] Starting MCXboxBroadcast Extension '
      ready_line='[mcxboxbroadcast] [Primary Session] Starting SessionManager'
      failure_line='extension will not start'
      ;;
    *)
      echo "error: artifacts.lock has extension ${extension}, which the smoke test has no start check for" >&2
      exit 1
      ;;
  esac
  problem_lines=" (WARN|ERROR)\]: \[Geyser-Spigot\] \[${extension}\] "
  deadline=$((SECONDS + 120))
  until extension_logs="$(docker logs "$name" 2>&1)" \
      && { grep --quiet --fixed-strings --regexp="$ready_line" --regexp="$failure_line" <<<"$extension_logs" \
        || grep --quiet --extended-regexp "$problem_lines" <<<"$extension_logs"; }; do
    if [[ "$(docker inspect --format '{{.State.Running}}' "$name")" != true ]] || ((SECONDS >= deadline)); then
      break
    fi
    sleep 2
  done
  if ! grep --quiet --fixed-strings "$start_line" <<<"$extension_logs" \
    || ! grep --quiet --fixed-strings "$ready_line" <<<"$extension_logs" \
    || grep --quiet --fixed-strings "$failure_line" <<<"$extension_logs" \
    || grep --quiet --extended-regexp "$problem_lines" <<<"$extension_logs"; then
    grep --after-context=3 --fixed-strings "[${extension}]" <<<"$extension_logs" | tail -n 40 || true
    echo "error: the ${extension} extension didn't start, or logged errors starting" >&2
    exit 1
  fi
  echo "extension ${extension} started"
done <"${repo_root}/artifacts.lock"

# The repo's MCXboxBroadcast config, by the one setting it changes from the
# file the pinned build generates, read back from the file the extension loaded.
# Its other settings are that file's defaults, and the config has a block
# scalar, which repo_settings can't read.
check_settings "$name" value "$(printf '%s\t%s\t%s' \
  plugins/Geyser-Spigot/extensions/mcxboxbroadcast/config.yml "\$['friend-sync']['expiry']['enabled']" false)" || exit 1
echo "MCXboxBroadcast keeps friends who haven't joined lately"

# The repo's SimpleVoice-Geyser config, by the settings it changes from the
# file the pinned build ships, read back from the file the plugin loaded: it
# adds missing keys at start, and its join message is a list, which
# repo_settings can't read. Web chat is off, so text chat stays in game where
# mutes and the filter see it; its default group is off, since OasisVoice
# refuses every group but its own.
svg_config=plugins/SimpleVoice-Geyser/config.yml
check_settings "$name" value "$(printf '%s\t%s\t%s\n' \
  "$svg_config" "\$['client']['web-chat-enabled']" false \
  "$svg_config" "\$['server']['group']['default']['enabled']" false \
  "$svg_config" "\$['updatechecker']['enable']" false)" || exit 1
echo "SimpleVoice-Geyser has web chat, its default group and its update check off"
# The page is the repo's, not the jar's, and the website's stylesheet and the
# script that picks its sky are served beside it, with the plugin build its
# client reports and the speech gate with RNNoise and its license.
voice_page="$(docker exec "$name" curl --silent --fail http://localhost:8080/)" || voice_page=""
if ! grep -q '<title>OASIS SMP Voice Chat</title>' <<<"$voice_page"; then
  echo "error: port 8080 doesn't serve the repo's voice page" >&2
  exit 1
fi
for asset in site/styles.css site/sky.js js/oasis.js js/svg-client-version.js \
    js/speech-gate.js js/speech-gate-worklet.js vendor/rnnoise.wasm vendor/rnnoise_simd.wasm \
    licenses/RNNoise-COPYING.txt; do
  if ! docker exec "$name" curl --silent --fail --output /dev/null "http://localhost:8080/$asset"; then
    echo "error: the voice page's $asset isn't served on port 8080" >&2
    exit 1
  fi
done
echo "SimpleVoice-Geyser serves the repo's voice page on port 8080"

# The Bedrock side of Technoblade's crown: Geyser's packs/ holds the repo's
# Bedrock pack, Geyser took it without complaint, and OasisTechnoblade defined
# the entity property that pack draws the crown by. A pack Geyser can't read is
# skipped with a WARN or ERROR that names it, and a property defined after
# Geyser asked for them never reaches Bedrock players.
if ! docker exec --user 1000 "$name" test -s /data/plugins/Geyser-Spigot/packs/oasis.mcpack; then
  echo "error: Geyser's packs/ has no oasis.mcpack" >&2
  exit 1
fi
geyser_logs="$(docker logs "$name" 2>&1)"
geyser_problems=' (WARN|ERROR)\]: \[Geyser-Spigot\] .*[Pp]ack'
if grep --quiet --extended-regexp "$geyser_problems" <<<"$geyser_logs"; then
  grep --extended-regexp "$geyser_problems" <<<"$geyser_logs" | head -n 20 || true
  echo "error: Geyser complained about a resource pack" >&2
  exit 1
fi
if ! grep --quiet --fixed-strings '[OasisTechnoblade] Defined the Bedrock entity property oasis:crowned on minecraft:pig' \
    <<<"$geyser_logs"; then
  echo "error: OasisTechnoblade didn't define the Bedrock entity property oasis:crowned, so Bedrock players see no crown" >&2
  exit 1
fi
echo "Geyser has the Bedrock pack and the crown's entity property"

# server.properties carries what the image sets: the required Java resource
# pack's URL, SHA-1, enforcement and prompt, and secure profiles not required,
# without which Bedrock players can't chat. CI checks that URL and SHA-1
# against the pack the site build carries.
pack_env="$(docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$image")"
pack_env_value() { sed -n "s/^$1=//p" <<<"$pack_env"; }
properties="$(docker exec --user 1000 "$name" cat /data/server.properties)"
for setting in "resource-pack RESOURCE_PACK" "resource-pack-sha1 RESOURCE_PACK_SHA1" \
    "require-resource-pack RESOURCE_PACK_ENFORCE" "resource-pack-prompt RESOURCE_PACK_PROMPT" \
    "enforce-secure-profile ENFORCE_SECURE_PROFILE"; do
  read -r key variable <<<"$setting"
  expected="$(pack_env_value "$variable")"
  # server.properties escapes `:` as `\:`.
  live="$(sed -n "s/^${key}=//p" <<<"$properties" | sed 's/\\:/:/g')"
  if [[ -z "$expected" || "$live" != "$expected" ]]; then
    echo "error: server.properties has ${key}=${live}, not the image's ${variable}=${expected}" >&2
    exit 1
  fi
done
if grep --quiet --fixed-strings 'resource pack prompt' <<<"$(docker logs "$name" 2>&1)"; then
  echo "error: the server couldn't read the resource pack prompt" >&2
  exit 1
fi
echo "the Java resource pack is required, at the image's URL and SHA-1, and secure profiles aren't"

# The Dockerfile's RCON_CMDS_STARTUP. The image runs them through RCON once the
# server listens and only logs a failure, so what they set is checked below,
# from these lines: one command each, without the `\n\` or closing quote.
startup_commands="$(sed -n '/^ENV RCON_CMDS_STARTUP="\\$/,/"$/{/^ENV /d;s/"$//;s/\\n\\$//;p;}' "${repo_root}/Dockerfile")"
deadline=$((SECONDS + 120))
until grep --quiet 'stopping rcon cmd service' <<<"$(docker logs "$name" 2>&1)"; do
  if ((SECONDS >= deadline)); then
    echo "error: the startup RCON commands didn't finish within 120s" >&2
    exit 1
  fi
  sleep 2
done

# LuckPerms' groups and tracks: every node and track in the repo's files found
# in what LuckPerms exports, so loaded and not just copied, and no group or
# track it has that the repo doesn't. Read as an export because LuckPerms
# answers RCON asynchronously and its replies never reach rcon-cli. The files
# have to be in the form LuckPerms writes them, which is all this reads.
lp_storage="${repo_root}/plugins/LuckPerms/yaml-storage"
rcon "lp export smoke-permissions --without-users" >/dev/null
deadline=$((SECONDS + 60))
until docker exec --user 1000 "$name" test -s /data/plugins/LuckPerms/smoke-permissions.json.gz; do
  if ((SECONDS >= deadline)); then
    echo "error: LuckPerms export didn't appear within 60s" >&2
    exit 1
  fi
  sleep 2
done
exported="$(docker exec --user 1000 "$name" gzip -dc /data/plugins/LuckPerms/smoke-permissions.json.gz)"
names_in() { find "$1" -name '*.yml' -exec basename {} .yml \; | LC_ALL=C sort | tr '\n' ' '; }
exported_names() { grep -o "\"$1\":{.*" <<<"$exported" | grep -o "\"[a-z0-9_-]*\":{\"$2\":" | cut -d'"' -f2 | LC_ALL=C sort | tr '\n' ' '; }
if [[ "$(exported_names groups nodes)" != "$(names_in "${lp_storage}/groups")" ]]; then
  echo "error: LuckPerms has groups $(exported_names groups nodes)but the repo has $(names_in "${lp_storage}/groups")" >&2
  exit 1
fi
lp_nodes=0
for file in "${lp_storage}"/groups/*.yml; do
  group="$(basename "$file" .yml)"
  group_nodes="$(jq --raw-output --arg group "$group" '(.groups[$group].nodes // [])[]
    | "\(.key)\t\(.value)\t\(.context // {} | to_entries | sort_by(.key) | map("\(.key)=\(.value)") | join(","))"' <<<"$exported")"
  # Each node as its key, value and contexts (`key=value`, comma-separated, in
  # key order), a tab between. A prefix is printed once its priority and
  # contexts are read.
  if ! nodes="$(awk '
    function prefix_done() {
      if (prefix != "" && priority == "") exit 1
      if (prefix != "") print "prefix." priority "." prefix "\ttrue\t" context
      prefix = priority = context = in_context = ""
    }
    /^[[:space:]]*(#|$)/ || /^name: / { next }
    /^[a-z]+:$/ { prefix_done(); section = $1; next }
    section == "permissions:" && /^- [^ :]+$/ { print $2 "\ttrue"; next }
    section == "permissions:" && /^- [^ :]+:$/ { node = substr($2, 1, length($2) - 1); next }
    section == "permissions:" && /^    value: (true|false)$/ && node != "" { print node "\t" $2; node = ""; next }
    section == "parents:" && /^- [^ :]+$/ { print "group." $2 "\ttrue"; next }
    section == "prefixes:" && /^- [^ :]+:$/ { prefix_done(); prefix = substr($2, 1, length($2) - 1); next }
    section == "prefixes:" && /^- \x27[^\x27]+\x27:$/ { prefix_done(); prefix = substr($0, 4, length($0) - 5); next }
    section == "prefixes:" && /^    priority: [0-9]+$/ && prefix != "" && priority == "" { priority = $2; next }
    section == "prefixes:" && /^    context:$/ && priority != "" && in_context == "" { in_context = 1; next }
    section == "prefixes:" && /^      [a-z0-9_-]+: \x27?[^ \x27]+\x27?$/ && in_context != "" {
      value = $2; gsub(/\x27/, "", value)
      context = context (context == "" ? "" : ",") substr($1, 1, length($1) - 1) "=" value
      next
    }
    { exit 1 }
    END { prefix_done() }' "$file")"; then
    echo "error: ${file#"${repo_root}/"} isn't in the form LuckPerms writes" >&2
    exit 1
  fi
  while IFS=$'\t' read -r node value context; do
    if ! grep --quiet --line-regexp --fixed-strings "${node}"$'\t'"${value}"$'\t'"${context}" <<<"$group_nodes"; then
      echo "error: LuckPerms' ${group} group doesn't have ${node} ${value}${context:+ in ${context}}" >&2
      exit 1
    fi
    lp_nodes=$((lp_nodes + 1))
  done <<<"$nodes"
done
if [[ "$(exported_names tracks groups)" != "$(names_in "${lp_storage}/tracks")" ]]; then
  echo "error: LuckPerms has tracks $(exported_names tracks groups)but the repo has $(names_in "${lp_storage}/tracks")" >&2
  exit 1
fi
for file in "${lp_storage}"/tracks/*.yml; do
  track="$(basename "$file" .yml)"
  groups="$(sed -n 's/^- \([^ ]*\)$/"\1"/p' "$file" | paste -sd, -)"
  if ! grep --quiet --fixed-strings "\"${track}\":{\"groups\":[${groups}]}" <<<"$exported"; then
    echo "error: LuckPerms' ${track} track isn't [${groups}]" >&2
    exit 1
  fi
done
echo "LuckPerms has the repo's groups, ${lp_nodes} nodes, and tracks"

# OasisStaff's /onduty and /offduty are registered, by the console being
# refused them. Whether going off duty hides a prefix, swaps inventories and
# changes game mode takes a player, which this can't be.
for duty in onduty offduty; do
  reply="$(rcon "$duty")"
  if [[ "$reply" != *"Only a player can go on or off duty."* ]]; then
    echo "error: /${duty} answered the console with '${reply}'" >&2
    exit 1
  fi
done
echo "/onduty and /offduty registered"

# OasisRestrictions' /silence and /unsilence, from the console, which needs no
# permission. Silencing one player, and that a silenced player is refused in
# chat and voice chat, and staff aren't, takes players.
for step in "silence:Chat and voice chat have been temporarily silenced." \
    "silence:Chat and voice chat are already silenced." \
    "unsilence:Chat and voice chat have been unsilenced." \
    "unsilence:Chat and voice chat aren't silenced." \
    "silence Nobody_Here:Nobody_Here isn't online." \
    "unsilence Nobody_Here:No player called Nobody_Here has joined."; do
  # Unquoted, so the player is an argument of its own.
  # shellcheck disable=SC2086
  reply="$(rcon ${step%%:*})"
  if [[ "$reply" != *"${step#*:}"* ]]; then
    echo "error: /${step%%:*} answered the console with '${reply}', not '${step#*:}'" >&2
    exit 1
  fi
done
echo "/silence and /unsilence silence chat and let it go"

# OasisRestrictions' /freeze and /unfreeze, from the console, which needs no
# permission. Freezing one player, and that a frozen player can't move or
# interact, and staff aren't frozen, takes players.
for step in "freeze:Everyone has been frozen." \
    "freeze:Everyone is already frozen." \
    "unfreeze:Everyone has been unfrozen." \
    "unfreeze:Nobody is frozen." \
    "freeze Nobody_Here:Nobody_Here isn't online." \
    "unfreeze Nobody_Here:No player called Nobody_Here has joined."; do
  # Unquoted, so the player is an argument of its own.
  # shellcheck disable=SC2086
  reply="$(rcon ${step%%:*})"
  if [[ "$reply" != *"${step#*:}"* ]]; then
    echo "error: /${step%%:*} answered the console with '${reply}', not '${step#*:}'" >&2
    exit 1
  fi
done
echo "/freeze and /unfreeze freeze players and let them go"

# OasisLocator's /locatorbar is registered, by the console being refused it.
# That opting out hides a player both ways takes two players, which this can't be.
reply="$(rcon locatorbar off)"
if [[ "$reply" != *"Not available in console."* ]]; then
  echo "error: /locatorbar off answered the console with '${reply}'" >&2
  exit 1
fi
echo "/locatorbar registered"

# OasisPvp's /pvp is registered, by the console being refused it, and /pvp
# config changes the wait after combat. Who can hurt whom takes two players.
reply="$(rcon pvp off)"
if [[ "$reply" != *"Not available in console."* ]]; then
  echo "error: /pvp off answered the console with '${reply}'" >&2
  exit 1
fi
reply="$(rcon pvp config)"
if [[ "$reply" != *"Players can turn PvP off 60 seconds after combat."* ]]; then
  echo "error: the wait after combat isn't 60 seconds by default: '${reply}'" >&2
  exit 1
fi
# Left changed, so the restart below shows the plugin saved it.
rcon pvp config wait 90 >/dev/null
reply="$(rcon pvp config)"
if [[ "$reply" != *"Players can turn PvP off 90 seconds after combat."* ]]; then
  echo "error: after setting the wait after combat to 90 seconds, /pvp config answered '${reply}'" >&2
  exit 1
fi
echo "/pvp registered, and /pvp config changes the wait after combat"

# OasisEnd's /end: the End is disabled until enabled, and takes either.
# Whether a portal turns an entity away takes an end portal, which a new world
# has none of near spawn.
end_state() { rcon end | sed 's/\x1b\[[0-9;]*m//g'; }
if [[ "$(end_state)" != *"The End is disabled."* ]]; then
  echo "error: the End isn't disabled before it's been enabled: '$(end_state)'" >&2
  exit 1
fi
rcon end enable >/dev/null
if [[ "$(end_state)" != *"The End is enabled."* ]]; then
  echo "error: /end enable left it reading '$(end_state)'" >&2
  exit 1
fi
rcon end disable >/dev/null
if [[ "$(end_state)" != *"The End is disabled."* ]]; then
  echo "error: /end disable left it reading '$(end_state)'" >&2
  exit 1
fi
# Left enabled, so the restart below shows the plugin read it back rather than its default.
rcon end enable >/dev/null
echo "/end disabled the End by default, and enables and disables it"

# OasisRules' /rules is registered and shows the repo's rules, by the console
# being shown the first rule, past any comment or heading. The message on
# joining takes a player. The number and the rule are colored apart, so the
# reply's color codes are dropped before it's matched.
first_rule="$(grep --invert-match --extended-regexp '^[[:space:]]*(#|\[.*\][[:space:]]*$|$)' "${repo_root}/plugins/OasisRules/rules.txt" | head -n 1 | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')"
reply="$(rcon rules | sed 's/\x1b\[[0-9;]*m//g')"
if [[ "$reply" != *"1. ${first_rule}"* ]]; then
  echo "error: /rules answered the console with '${reply}'" >&2
  exit 1
fi
echo "/rules registered"

# OasisCommands' /commands lists, for RCON, which every requirement and
# permission lets through, each of the repo's plugins' commands and the others
# it names, by plain name: plugins' commands, a subcommand (/grim spectate) and
# one of the server's own (/tp). It lists neither a namespaced label nor
# /commands itself. Which ones a player is shown takes a player.
reply="$(rcon commands | sed 's/\x1b\[[0-9;]*m//g')"
for command in ban egg end endersee freeze graves "grim spectate" invsee locatorbar mute offduty onduty pvp rules silence technoblade tp unfreeze unsilence; do
  if [[ "$reply" != *"/${command} - "* ]]; then
    echo "error: /commands didn't list /${command}: '${reply}'" >&2
    exit 1
  fi
done
if [[ "$reply" == *"/commands - "* || "$reply" =~ /[a-z0-9_.-]+:[a-z0-9_-]+\ -\  ]]; then
  echo "error: /commands listed itself or a namespaced label: '${reply}'" >&2
  exit 1
fi
echo "/commands lists the Oasis commands"

# OasisEgg's /egg finds an egg placed as a block and one in a shulker box in a
# chest, in a chunk held loaded, and, once the chunk is let go, finds them where
# they were when it unloaded. Positive coordinates: rcon-cli reads a leading
# `-` as a flag.
reply="$(rcon egg)"
if [[ "$reply" != *"No dragon egg found."* ]]; then
  echo "error: /egg found an egg in a new world: '${reply}'" >&2
  exit 1
fi
rcon forceload add 4000 4000 >/dev/null
rcon setblock 4000 100 4000 minecraft:stone >/dev/null
rcon setblock 4000 101 4000 minecraft:dragon_egg >/dev/null
rcon setblock 4002 100 4000 minecraft:chest >/dev/null
rcon 'item replace block 4002 100 4000 container.0 with minecraft:shulker_box[minecraft:container=[{slot:0,item:{id:"minecraft:dragon_egg",count:1}}]]' >/dev/null
placed='placed as a block at 4000 101 4000 in minecraft:overworld'
boxed='in a shulker box in a chest at 4002 100 4000 in minecraft:overworld'
reply="$(rcon egg)"
if [[ "$reply" != *"2 dragon eggs:"*"$placed"*"$boxed"* ]]; then
  echo "error: /egg didn't find the eggs in a loaded chunk: '${reply}'" >&2
  exit 1
fi
rcon forceload remove 4000 4000 >/dev/null
deadline=$((SECONDS + 60))
until reply="$(rcon egg)" && [[ "$reply" == *"$placed, as of "*", when its chunk unloaded"*"$boxed, as of "* ]]; do
  if ((SECONDS >= deadline)); then
    echo "error: /egg didn't report the eggs where they were within 60s of their chunk being let go: '${reply}'" >&2
    exit 1
  fi
  sleep 2
done
echo "/egg finds eggs in loaded and unloaded chunks"

# A new world has no Technoblade until /technoblade add. From then until
# /technoblade remove, OasisTechnoblade keeps one pig, Technoblade, which
# respawns where it dies, never has a second, and teleports out of a trap. The
# first spawn's column has random terrain in this world, so the pig is moved
# onto a platform pinned
# above any terrain, inside forceloaded chunks so selectors see it, and wider
# than the plugin's 48-block searches from near its centre. Positive
# coordinates: rcon-cli reads a leading `-` as a flag. Replies are colored, so
# their color codes are dropped.
technoblade() { rcon technoblade | sed 's/\x1b\[[0-9;]*m//g'; }
technoblade_uuid() { sed -n 's/^Technoblade \([0-9a-f-]\{36\}\) .*/\1/p' <<<"$1"; }
# The pig's block position, from a reply saying where it is now, as `x y z`.
technoblade_at() { sed -n 's/.* is at \([0-9]*\) \([0-9]*\) \([0-9]*\) in minecraft:overworld\.$/\1 \2 \3/p' <<<"$1"; }
count_of() {
  local reply
  reply="$(rcon "$1")"
  if [[ "$reply" =~ Count:\ ([0-9]+) ]]; then echo "${BASH_REMATCH[1]}"; else echo 0; fi
}
technoblade_count() { count_of 'execute if entity @e[type=pig,tag=technoblade]'; }
# Technoblade's crown as Java players see it, painted on its head: the pig
# variant from datapacks/80-oasis-technoblade/. Bedrock players' crown is set
# as Geyser sends the pig to them, which needs a Bedrock client to see.
crowned() {
  [[ "$(rcon 'data get entity @e[type=pig,tag=technoblade,limit=1] variant')" == *'"oasis:technoblade"'* ]]
}
named() { [[ "$(rcon 'data get entity @e[type=pig,tag=technoblade,limit=1] CustomName')" != *"Found no elements"* ]]; }
absent="Technoblade isn't in the world; /technoblade add places it."
reply="$(technoblade)"
if [[ "$reply" != "$absent" || "$(technoblade_count)" != 0 ]]; then
  echo "error: a new world has a Technoblade before /technoblade add ($(technoblade_count) found): '${reply}'" >&2
  exit 1
fi
rcon technoblade add >/dev/null
reply="$(technoblade)"
first_uuid="$(technoblade_uuid "$reply")"
if [[ -z "$first_uuid" ]]; then
  echo "error: /technoblade reports no recorded pig after /technoblade add: '${reply}'" >&2
  exit 1
fi
if [[ "$(rcon technoblade add | sed 's/\x1b\[[0-9;]*m//g')" != "Technoblade is already in the world;"* \
    || "$(technoblade_uuid "$(technoblade)")" != "$first_uuid" ]]; then
  echo "error: a second /technoblade add wasn't refused: '$(technoblade)'" >&2
  exit 1
fi
rcon forceload add 4896 4896 5104 5104 >/dev/null
deadline=$((SECONDS + 120))
until [[ "$(rcon fill 4910 300 4910 5090 300 5090 minecraft:stone)" == *"Successfully filled"* ]]; do
  if ((SECONDS >= deadline)); then
    echo "error: couldn't fill the Technoblade platform within 120s of forceloading it" >&2
    exit 1
  fi
  sleep 2
done
rcon technoblade respawn 5000 5000 >/dev/null
reply="$(technoblade)"
pig_uuid="$(technoblade_uuid "$reply")"
if [[ "$(technoblade_count)" != 1 || "$pig_uuid" == "$first_uuid" || "$(technoblade_at "$reply")" != *" 301 "* ]]; then
  echo "error: after respawn there isn't exactly one new Technoblade on the platform at y 301 ($(technoblade_count) found): '${reply}'" >&2
  exit 1
fi
if ! crowned; then
  echo "error: after respawn Technoblade isn't the crowned variant: $(rcon 'data get entity @e[type=pig,tag=technoblade,limit=1] variant')" >&2
  exit 1
fi
if named; then
  echo "error: Technoblade has a name after respawn" >&2
  exit 1
fi
# A name tag is refused by an event only a player fires; a name set any other
# way is taken off.
rcon 'data merge entity @e[type=pig,tag=technoblade,limit=1] {CustomName:"Dinnerbone",CustomNameVisible:1b}' >/dev/null
deadline=$((SECONDS + 5))
while named; do
  if ((SECONDS >= deadline)); then
    echo "error: a name set on Technoblade with /data merge was still there after 5s" >&2
    exit 1
  fi
  sleep 1
done
# Where it dies, to look for drops. Only items: a mob drops experience only
# when a player hurt it, which no command here stands in for, so the
# experience half of 109's death handler goes unchecked.
read -r dead_x dead_y dead_z <<<"$(technoblade_at "$reply")"
rcon 'kill @e[type=pig,tag=technoblade]' >/dev/null
deadline=$((SECONDS + 10))
until reply="$(technoblade)" && [[ "$(technoblade_count)" == 1 && "$(technoblade_uuid "$reply")" != "$pig_uuid" ]] \
  && crowned && ! named; do
  if ((SECONDS >= deadline)); then
    echo "error: Technoblade wasn't replaced by one new, crowned, unnamed pig within 10s of being killed ($(technoblade_count) found): '${reply}'" >&2
    exit 1
  fi
  sleep 1
done
# The death is logged. "Technoblade never dies." goes to a player who killed
# it and to nobody else, and /kill has no player behind it.
if ! grep --quiet --extended-regexp '\[OasisTechnoblade\] Technoblade died at [0-9]+ [0-9]+ [0-9]+ in minecraft:overworld' \
    <<<"$(docker logs "$name" 2>&1)"; then
  echo "error: Technoblade's death wasn't logged" >&2
  exit 1
fi
items_dropped="$(count_of "execute if entity @e[type=item,x=${dead_x},y=${dead_y},z=${dead_z},distance=..16]")"
if [[ "$items_dropped" != 0 ]]; then
  echo "error: Technoblade dropped ${items_dropped} items when killed, near ${dead_x} ${dead_y} ${dead_z}" >&2
  exit 1
fi
# A 1x1 cell, walls two high on each side of the block the pig is in. It may
# walk off before the walls are up, so they are built again around wherever it
# is until it is inside them.
trapped_at=""
for _ in 1 2 3; do
  reply="$(technoblade)"
  read -r x y z <<<"$(technoblade_at "$reply")"
  if [[ -z "$z" ]]; then
    echo "error: /technoblade didn't report where Technoblade is now: '${reply}'" >&2
    exit 1
  fi
  rcon fill $((x - 1)) "$y" $((z - 1)) $((x + 1)) $((y + 1)) $((z - 1)) minecraft:stone >/dev/null
  rcon fill $((x - 1)) "$y" $((z + 1)) $((x + 1)) $((y + 1)) $((z + 1)) minecraft:stone >/dev/null
  rcon fill $((x - 1)) "$y" "$z" $((x - 1)) $((y + 1)) "$z" minecraft:stone >/dev/null
  rcon fill $((x + 1)) "$y" "$z" $((x + 1)) $((y + 1)) "$z" minecraft:stone >/dev/null
  if [[ "$(technoblade_at "$(technoblade)")" == "$x $y $z" ]]; then
    trapped_at="$x $y $z"
    break
  fi
done
if [[ -z "$trapped_at" ]]; then
  echo "error: couldn't box Technoblade in: it kept walking off" >&2
  exit 1
fi
trapped_logged="Technoblade teleported out of a trap at ${trapped_at} in minecraft:overworld"
deadline=$((SECONDS + 30))
until reply="$(technoblade)" && read -r px _ pz <<<"$(technoblade_at "$reply")" \
  && [[ -n "$px" ]] && ((px < x - 1 || px > x + 1 || pz < z - 1 || pz > z + 1)) \
  && grep --quiet --fixed-strings "$trapped_logged" <<<"$(docker logs "$name" 2>&1)"; do
  if ((SECONDS >= deadline)); then
    echo "error: Technoblade didn't teleport out of a box at ${trapped_at} within 30s: '${reply}'" >&2
    exit 1
  fi
  sleep 2
done
if ! crowned; then
  echo "error: after teleporting out of a trap, Technoblade isn't the crowned variant" >&2
  exit 1
fi
pig_uuid="$(technoblade_uuid "$reply")"
rcon 'summon minecraft:pig 5020 301 5020 {Tags:["technoblade"]}' >/dev/null
deadline=$((SECONDS + 10))
until [[ "$(technoblade_count)" == 1 ]]; do
  if ((SECONDS >= deadline)); then
    echo "error: a summoned pig tagged technoblade wasn't removed within 10s ($(technoblade_count) found)" >&2
    exit 1
  fi
  sleep 1
done
if [[ "$(technoblade_uuid "$(technoblade)")" != "$pig_uuid" ]]; then
  echo "error: summoning a second pig tagged technoblade changed which pig is Technoblade: '$(technoblade)'" >&2
  exit 1
fi
# Removed, it is gone and stays gone; added again on the platform, it is a new pig.
rcon technoblade remove >/dev/null
reply="$(technoblade)"
if [[ "$reply" != "$absent" || "$(technoblade_count)" != 0 ]]; then
  echo "error: Technoblade is still there after /technoblade remove ($(technoblade_count) found): '${reply}'" >&2
  exit 1
fi
rcon technoblade add 5000 5000 >/dev/null
reply="$(technoblade)"
if [[ "$(technoblade_count)" != 1 || -z "$(technoblade_uuid "$reply")" || "$(technoblade_uuid "$reply")" == "$pig_uuid" \
    || "$(technoblade_at "$reply")" != *" 301 "* ]] || ! crowned; then
  echo "error: after remove and add there isn't exactly one new, crowned Technoblade on the platform at y 301 ($(technoblade_count) found): '${reply}'" >&2
  exit 1
fi
pig_uuid="$(technoblade_uuid "$reply")"
# A setting is its default until set, and takes only a value within its
# bounds. That it is still saved after a restart is checked below.
rumor_interval() { rcon technoblade config get rumor | sed 's/\x1b\[[0-9;]*m//g' | grep '^rumor interval = ' || true; }
if [[ "$(rumor_interval)" != "rumor interval = 30 minutes" ]]; then
  echo "error: the rumor interval isn't 30 minutes by default: '$(rumor_interval)'" >&2
  exit 1
fi
rcon technoblade config set rumor interval 0 >/dev/null
if [[ "$(rumor_interval)" != "rumor interval = 0 minutes (30 by default)" ]]; then
  echo "error: after setting the rumor interval to 0, which turns rumors off, it reads '$(rumor_interval)'" >&2
  exit 1
fi
rcon technoblade config set rumor interval 1441 >/dev/null
rcon technoblade config set rumor interval 45 >/dev/null
if [[ "$(rumor_interval)" != "rumor interval = 45 minutes (30 by default)" ]]; then
  echo "error: after setting the rumor interval to 1441, which is out of bounds, and then 45, it reads '$(rumor_interval)'" >&2
  exit 1
fi
every_setting="$(rcon technoblade config)"
if [[ "$every_setting" != *"hit damage = 6 health"* || "$every_setting" != *"stare reach = 32 blocks"* ]]; then
  echo "error: /technoblade config doesn't list every subject's settings: '${every_setting}'" >&2
  exit 1
fi
rcon forceload remove all >/dev/null
echo "Technoblade is absent until added, respawns once when killed, teleports out of a trap, has no duplicates, and goes when removed, crowned throughout and with no name"

# FasterHappyGhast gives a happy ghast the repo's base-speed while it's ridden,
# by a pig here, and vanilla's speed once it isn't.
ghast_base_speed="$(sed -n 's/^base-speed: //p' "${repo_root}/plugins/FasterHappyGhast/config.yml")"
ghast_speed_is() {
  [[ "$(rcon 'attribute @e[type=happy_ghast,tag=smoke,limit=1] minecraft:flying_speed base get' | sed 's/\x1b\[[0-9;]*m//g')" == *" is $1" ]]
}
expect_ghast_speed() {
  local deadline=$((SECONDS + 30))
  until ghast_speed_is "$1"; do
    if ((SECONDS >= deadline)); then
      echo "error: $2, a happy ghast's flying_speed isn't $1: $(rcon 'attribute @e[type=happy_ghast,tag=smoke,limit=1] minecraft:flying_speed base get')" >&2
      exit 1
    fi
    sleep 1
  done
}
rcon forceload add 4000 4000 >/dev/null
deadline=$((SECONDS + 60))
until [[ "$(rcon 'summon minecraft:happy_ghast 4008 200 4008 {NoAI:1b,Tags:["smoke"]}')" == *"Summoned"* ]]; do
  if ((SECONDS >= deadline)); then
    echo "error: couldn't summon a happy ghast within 60s" >&2
    exit 1
  fi
  sleep 1
done
rcon 'summon minecraft:pig 4008 205 4008 {NoAI:1b,Tags:["smoke"]}' >/dev/null
expect_ghast_speed 0.05 "before anything rides it"
rcon 'ride @e[type=pig,tag=smoke,limit=1] mount @e[type=happy_ghast,tag=smoke,limit=1]' >/dev/null
expect_ghast_speed "$ghast_base_speed" "with a rider"
rcon 'ride @e[type=pig,tag=smoke,limit=1] dismount' >/dev/null
expect_ghast_speed 0.05 "once its rider gets off"
rcon 'kill @e[tag=smoke]' >/dev/null
rcon forceload remove all >/dev/null
echo "a happy ghast flies at ${ghast_base_speed} while ridden, and at vanilla's 0.05 otherwise"

# The world borders, by width; `worldborder get` doesn't report the center.
# Every `worldborder set` line has to parse, so a reworded one fails here
# instead of going unchecked.
borders=()
while read -r border; do
  borders+=("$border")
done < <(sed -n 's/^execute in minecraft:\([a-z_]*\) run worldborder set \([0-9]*\)$/\1 \2/p' <<<"$startup_commands")
if ((${#borders[@]} != $(grep -c 'worldborder set' <<<"$startup_commands"))); then
  echo "error: a worldborder set line in the Dockerfile isn't 'execute in minecraft:<dimension> run worldborder set <width>'" >&2
  exit 1
fi
for border in ${borders[@]+"${borders[@]}"}; do
  read -r dimension width <<<"$border"
  reply="$(rcon "execute in minecraft:${dimension} run worldborder get")"
  if ! grep --quiet --fixed-strings "currently ${width} block(s) wide" <<<"$reply"; then
    echo "error: the ${dimension} border isn't ${width} wide: ${reply}" >&2
    exit 1
  fi
  echo "${dimension} border ${width} wide"
done

# The spawn point, by the reply the image logged for `setworldspawn`: no
# command reports it.
if ! read -r spawn_x spawn_y spawn_z < <(sed -n 's/^setworldspawn \(-*[0-9]*\) \(-*[0-9]*\) \(-*[0-9]*\)$/\1 \2 \3/p' <<<"$startup_commands"); then
  echo "error: no 'setworldspawn <x> <y> <z>' line in the Dockerfile" >&2
  exit 1
fi
startup_replies="$(docker logs "$name" 2>&1 | sed 's/\x1b\[[0-9;]*m//g')"
if ! grep --quiet --fixed-strings "[Rcon loop] Set the world spawn point to ${spawn_x}, ${spawn_y}, ${spawn_z} " <<<"$startup_replies"; then
  echo "error: the world spawn wasn't set to ${spawn_x} ${spawn_y} ${spawn_z}" >&2
  exit 1
fi
echo "world spawn at ${spawn_x} ${spawn_y} ${spawn_z}"

# The game rules, each read back in the dimension it was set in: the overworld
# unless the line runs it `execute in` another. Every `gamerule` line has to
# parse, so a reworded one fails here instead of going unchecked.
rules=()
while read -r rule; do
  rules+=("$rule")
done < <(sed -n 's/^gamerule \([a-z_]*\) \([a-z0-9]*\)$/minecraft:overworld \1 \2/p;s/^execute in \(minecraft:[a-z_]*\) run gamerule \([a-z_]*\) \([a-z0-9]*\)$/\1 \2 \3/p' <<<"$startup_commands")
if ((${#rules[@]} != $(grep -c 'gamerule ' <<<"$startup_commands"))); then
  echo "error: a gamerule line in the Dockerfile isn't '[execute in minecraft:<dimension> run ]gamerule <rule> <value>'" >&2
  exit 1
fi
for rule in ${rules[@]+"${rules[@]}"}; do
  read -r dimension rule_name rule_value <<<"$rule"
  reply="$(rcon "execute in ${dimension} run gamerule ${rule_name}")"
  if ! grep --quiet --extended-regexp "currently set to ${rule_value}$" <<<"$reply"; then
    echo "error: ${rule_name} in ${dimension} isn't ${rule_value}: ${reply}" >&2
    exit 1
  fi
  echo "${rule_name} ${rule_value} in ${dimension}"
done

# The scores, each read back. Every `scoreboard players set` line has to parse,
# so a reworded one fails here instead of going unchecked.
scores=()
while read -r score; do
  scores+=("$score")
done < <(sed -n 's/^scoreboard players set \([^ ]*\) \([^ ]*\) \(-*[0-9]*\)$/\1 \2 \3/p' <<<"$startup_commands")
if ((${#scores[@]} != $(grep -c '^scoreboard players set ' <<<"$startup_commands"))); then
  echo "error: a scoreboard line in the Dockerfile isn't 'scoreboard players set <holder> <objective> <value>'" >&2
  exit 1
fi
for score in ${scores[@]+"${scores[@]}"}; do
  read -r holder objective score_value <<<"$score"
  reply="$(rcon scoreboard players get "$holder" "$objective")"
  if ! grep --quiet --fixed-strings "${holder} has ${score_value} [" <<<"$reply"; then
    echo "error: ${holder} ${objective} isn't ${score_value}: ${reply}" >&2
    exit 1
  fi
  echo "${holder} ${objective} ${score_value}"
done

# A new world logs each datapack it enables, in load order, lowest precedence
# first; a pack that fails to load stops the world loading, so the server never
# gets to "Done". `datapack list` can't stand in for this: its reply is cut
# short after a few packs. A new world enables them in name order, the lock's
# and the repo's own interleaved.
expected=()
while read -r pack; do
  expected+=("$pack")
done < <(
  {
    while read -r kind pack _ || [[ -n "${kind:-}" ]]; do
      if [[ "${kind:-}" == datapack ]]; then echo "$pack"; fi
    done <"${repo_root}/artifacts.lock"
    for dir in "${repo_root}"/datapacks/*/; do basename "$dir"; done
  } | LC_ALL=C sort
)
loaded=()
while read -r pack; do
  loaded+=("$pack")
done < <(sed -n 's/.*Found new data pack file\/\(.*\)\.zip, loading it automatically.*/\1/p' <<<"$logs")
echo "datapacks, in load order: ${loaded[*]}"
if [[ "${loaded[*]}" != "${expected[*]}" ]]; then
  echo "error: expected these datapacks, in this order: ${expected[*]}" >&2
  exit 1
fi
echo "every datapack enabled, in name order"

# The Xaero fair-play pack's load function made its join-tracking objective.
# Asked for by name, since `scoreboard objectives list` is cut short too: an
# empty score is the answer an existing objective gives.
if ! grep --quiet --fixed-strings 'none is set' <<<"$(rcon scoreboard players get '#smoke' xaero_fair_play)"; then
  echo "error: the xaero_fair_play objective doesn't exist; its pack's load function didn't run" >&2
  exit 1
fi
echo "xaero fair-play pack loaded"

# The transport a Geyser build before 1273 wrote into its config on the world
# volume, there for the restart below to start with.
geyser_config=/data/plugins/Geyser-Spigot/config.yml
docker exec --user 1000 "$name" sed --in-place 's/^  transport: nethernet$/  transport: raknet/' "$geyser_config"
if ! docker exec --user 1000 "$name" grep --quiet --line-regexp '  transport: raknet' "$geyser_config"; then
  echo "error: couldn't set bedrock.transport to raknet in ${geyser_config}" >&2
  exit 1
fi

echo "stopping"
docker stop --time "$stop_timeout_seconds" "$name" >/dev/null
exit_code="$(docker inspect --format '{{.State.ExitCode}}' "$name")"
if [[ "$exit_code" != 0 ]]; then
  docker logs "$name" 2>&1 | tail -n 100
  echo "error: the server exited ${exit_code} on stop, not 0" >&2
  exit 1
fi

# The WorldGuard regions OasisRegions set up, from the regions file WorldGuard
# saved on the way down, against plugins/OasisRegions/regions.txt. Each
# region's flags are saved on one line, which YAML may wrap, so the file is read
# with its whitespace collapsed.
regions="$(docker cp "${name}:/data/plugins/WorldGuard/worlds/world/regions.yml" - | tar -xO | tr -s ' \n' ' ')"
declare -A region_bounds=() region_flag_lines=() region_text_flag_lines=()
region=""
while IFS= read -r line || [[ -n "$line" ]]; do
  read -r line <<<"$line"
  if [[ "$line" =~ ^(#|$) ]]; then
    continue
  elif [[ "$line" =~ ^\[([a-z0-9_-]+)\]$ ]]; then
    region="${BASH_REMATCH[1]}"
    region_flag_lines[$region]=""
    region_text_flag_lines[$region]=""
  elif [[ -n "$region" && "$line" =~ ^corners\ (-?[0-9]+),(-?[0-9]+),(-?[0-9]+)\ (-?[0-9]+),(-?[0-9]+),(-?[0-9]+)$ ]]; then
    x1="${BASH_REMATCH[1]}" y1="${BASH_REMATCH[2]}" z1="${BASH_REMATCH[3]}"
    x2="${BASH_REMATCH[4]}" y2="${BASH_REMATCH[5]}" z2="${BASH_REMATCH[6]}"
    region_bounds[$region]="min: {x: $((x1 < x2 ? x1 : x2)), y: $((y1 < y2 ? y1 : y2)), z: $((z1 < z2 ? z1 : z2))} max: {x: $((x1 > x2 ? x1 : x2)), y: $((y1 > y2 ? y1 : y2)), z: $((z1 > z2 ? z1 : z2))}"
  elif [[ -n "$region" && "$line" =~ ^([a-z-]+)\ (allow|deny)$ ]]; then
    region_flag_lines[$region]+="${BASH_REMATCH[1]} ${BASH_REMATCH[2]}"$'\n'
  elif [[ -n "$region" && "$line" =~ ^([a-z-]+)\ \"(.*)\"$ ]]; then
    region_text_flag_lines[$region]+="${BASH_REMATCH[1]} ${BASH_REMATCH[2]}"$'\n'
  else
    echo "error: a line in plugins/OasisRegions/regions.txt isn't [name], corners x,y,z x,y,z, <flag> allow|deny, or <flag> \"<text>\" under a [name]: ${line}" >&2
    exit 1
  fi
done <"${repo_root}/plugins/OasisRegions/regions.txt"
for region in "${!region_flag_lines[@]}"; do
  if [[ -z "${region_bounds[$region]+set}" ]]; then
    echo "error: the ${region} region in plugins/OasisRegions/regions.txt has no corners line" >&2
    exit 1
  fi
done
if [[ -z "${region_bounds[spawn]+set}" ]]; then
  echo "error: plugins/OasisRegions/regions.txt doesn't define the spawn region" >&2
  exit 1
fi
for region in "${!region_bounds[@]}"; do
  bounds="${region_bounds[$region]}"
  if ! grep --quiet --fixed-strings " ${region}: ${bounds}" <<<"$regions"; then
    echo "error: the ${region} region isn't ${bounds}: ${regions}" >&2
    exit 1
  fi
  # The first flags after the region's own name are its own.
  region_flags="$({ grep --only-matching 'flags: {[^}]*}' <<<"${regions#* "${region}": min: }" || true; } \
    | head -n 1 | sed 's/^flags: {\(.*\)}$/\1/')"
  flag_count=0
  while read -r flag_name flag_value; do
    [[ -n "$flag_name" ]] || continue
    if ! grep --quiet --extended-regexp "(^|, )${flag_name}: ${flag_value}(,|$)" <<<"$region_flags"; then
      echo "error: the ${region} region doesn't have ${flag_name} ${flag_value}: ${region_flags}" >&2
      exit 1
    fi
    flag_count=$((flag_count + 1))
  done <<<"${region_flag_lines[$region]}"
  # WorldGuard saves text single-quoted, with each quote in it doubled, and
  # each &-code colour in it as the § code it stands for.
  while read -r flag_name flag_text; do
    [[ -n "$flag_name" ]] || continue
    saved_text="$(sed -E 's/&([0123456789abcdefklmnor])/§\1/g' <<<"$flag_text")"
    if ! grep --quiet --fixed-strings "${flag_name}: '${saved_text//\'/\'\'}'" <<<"$region_flags"; then
      echo "error: the ${region} region doesn't have ${flag_name} '${saved_text}': ${region_flags}" >&2
      exit 1
    fi
    flag_count=$((flag_count + 1))
  done <<<"${region_text_flag_lines[$region]}"
  echo "${region} region ${bounds}, with ${flag_count} flags"
done

# The image's WorldGuard is the one scripts/patch-worldguard.py wrote: the class
# it patches holds the delay as a long 1500 (CONSTANT_Long, tag 5).
worldguard_delays="$(docker run --rm --entrypoint sh "$image" -c \
  'unzip -p /plugins/WorldGuard.jar com/sk89q/worldguard/bukkit/listener/RegionProtectionListener.class \
    | od -An -v -tx1 | tr -d " \n" | grep -o 0500000000000005dc | wc -l')"
if [[ "$worldguard_delays" != 1 ]]; then
  echo "error: the image's WorldGuard.jar isn't patched to a 1500 ms region message delay" >&2
  exit 1
fi
echo "WorldGuard's region message delay is 1500 ms"

# The image's SimpleVoice-Geyser is the one scripts/patch-simplevoice-geyser.py
# wrote: SvgCommand returns at once when /svg pswd has no password (ifnull to
# return true, then iconst_0 where GeyserHook.isEnabled was), and PswdCommand's
# usage line names the confirm and says a password can't have spaces.
svg_pswd_patches="$(docker run --rm --entrypoint sh "$image" -c \
  'unzip -p /plugins/SimpleVoice-Geyser.jar io/github/theodoremeyer/simplevoicegeyser/spigotmc/impl/SvgCommand.class \
    | od -An -v -tx1 | tr -d " \n" | grep -o 2b1258b60086c6fff803000099001a | wc -l
  unzip -p /plugins/SimpleVoice-Geyser.jar io/github/theodoremeyer/simplevoicegeyser/core/commands/svg/PswdCommand.class \
    | grep -c -a "Usage: /svg pswd <password> confirm. Your password can.t have spaces."')"
if [[ "$(tr -d ' ' <<<"$svg_pswd_patches")" != $'1\n1' ]]; then
  echo "error: the image's SimpleVoice-Geyser.jar isn't patched to check /svg pswd only for a typed password" >&2
  exit 1
fi
echo "SimpleVoice-Geyser's /svg pswd warns and asks to confirm only for a typed password"

# The image's GrimAC is the one grim-fluid-patch/ wrote: only the patched class
# refers to BUBBLE_COLUMN.
grim_bubble_columns="$(docker run --rm --entrypoint sh "$image" -c \
  'unzip -p /plugins/GrimAC.jar \
    ac/grim/grimac/shaded/com/github/retrooper/packetevents/protocol/world/states/WrappedBlockState.class \
    | grep -a -o BUBBLE_COLUMN | wc -l')"
if [[ "$grim_bubble_columns" -lt 1 ]]; then
  echo "error: the image's GrimAC.jar isn't the one grim-fluid-patch/ patched" >&2
  exit 1
fi
echo "GrimAC counts bubble columns as water"

# Each grim.exempt node the repo grants names a check the image's GrimAC has.
# Grim names the permission after a check's name lowercased; its check classes
# are named the same, so the class names stand in for it.
grim_checks="$(docker run --rm --entrypoint sh "$image" -c \
  'unzip -l /plugins/GrimAC.jar "ac/grim/grimac/checks/impl/*"' \
  | sed -n 's|.*/\([A-Za-z0-9_]*\)\.class$|\1|p' | tr '[:upper:]' '[:lower:]')" \
  || { echo "error: can't list the checks in the image's GrimAC.jar" >&2; exit 1; }
while read -r check; do
  if ! grep --quiet --line-regexp --fixed-strings "$check" <<<"$grim_checks"; then
    echo "error: grim.exempt.${check} names no check the image's GrimAC has" >&2
    exit 1
  fi
done < <(grep -h -o 'grim\.exempt\.[a-z0-9_]*' "${lp_storage}"/groups/*.yml | sed 's/^grim\.exempt\.//')
echo "Every grim.exempt node names a GrimAC check"

# A LuckPerms group file and an OasisFilter word list file the repo doesn't
# have, left on the world volume as ones deleted from the repo would be, are
# gone once the server starts again. MCXboxBroadcast's token cache, which the
# image doesn't ship, is still there, so the sign-in lasts across restarts and
# deploys. Only that it exists: the extension reads it at start, and may
# rewrite content it can't use.
stale_files=(
  /data/plugins/LuckPerms/yaml-storage/groups/smoke-stale.yml
  /data/plugins/OasisFilter/lists/slurs/smoke-stale.txt
)
xbox_token_cache=/data/plugins/Geyser-Spigot/extensions/mcxboxbroadcast/cache.json
stale_dir="$(mktemp -d)"
echo "# left by the smoke test" >"${stale_dir}/content"
for stale_file in "${stale_files[@]}" "$xbox_token_cache"; do
  cp "${stale_dir}/content" "${stale_dir}/$(basename "$stale_file")"
  COPYFILE_DISABLE=1 tar -c --no-xattrs -C "$stale_dir" "$(basename "$stale_file")" | docker cp - "${name}:$(dirname "$stale_file")"
done
rm -r "$stale_dir"
restarted_at="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
docker start "$name" >/dev/null
deadline=$((SECONDS + 120))
until grep --quiet --fixed-strings 'Copying any plugins from' <<<"$(docker logs --since "$restarted_at" "$name" 2>&1)"; do
  if ((SECONDS >= deadline)); then
    echo "error: the restarted server didn't copy its plugins within 120s" >&2
    exit 1
  fi
  sleep 2
done
for stale_file in "${stale_files[@]}"; do
  if docker exec --user 1000 "$name" test -e "$stale_file"; then
    echo "error: ${stale_file} survived a restart" >&2
    exit 1
  fi
done
echo "LuckPerms groups and OasisFilter word lists the repo doesn't have are removed at start"
if ! docker exec --user 1000 "$name" test -e "$xbox_token_cache"; then
  echo "error: ${xbox_token_cache} didn't survive a restart" >&2
  exit 1
fi
echo "MCXboxBroadcast's sign-in survives a restart"
# OasisTechnoblade's record of which pig is Technoblade, which the image doesn't ship.
if ! docker exec --user 1000 "$name" grep --quiet --fixed-strings "$pig_uuid" /data/plugins/OasisTechnoblade/pig.txt; then
  echo "error: OasisTechnoblade's record of Technoblade ${pig_uuid} didn't survive a restart" >&2
  exit 1
fi
if ! docker exec --user 1000 "$name" grep --quiet --line-regexp 'RUMOR_INTERVAL 45' /data/plugins/OasisTechnoblade/config.txt; then
  echo "error: OasisTechnoblade's rumor interval, set to 45 minutes, didn't survive a restart" >&2
  exit 1
fi
echo "Technoblade's record and its settings survive a restart"
if [[ "$(feature_seed_lines "$ore_seeds_file")" != "$initial_ore_seeds" ]]; then
  echo "error: the ore seeds in ${ore_seeds_file} changed across a restart" >&2
  exit 1
fi
echo "the ore seeds survive a restart"

# Geyser is still on NetherNet with `raknet` in its config, which it left as is.
check_geyser_nethernet "$restarted_at" || exit 1
if ! grep --quiet --fixed-strings '[OasisEnd] The End is enabled' <<<"$(docker logs --since "$restarted_at" "$name" 2>&1)"; then
  echo "error: OasisEnd didn't start with the End enabled, as /end enable left it before the restart" >&2
  exit 1
fi
echo "The End's state survives a restart"
deadline=$((SECONDS + startup_deadline_seconds))
until reply="$(rcon pvp config 2>&1)" && [[ "$reply" == *"Players can turn PvP off 90 seconds after combat."* ]]; do
  if ((SECONDS >= deadline)); then
    echo "error: the wait after combat, set to 90 seconds, didn't survive a restart: '${reply}'" >&2
    exit 1
  fi
  sleep 2
done
echo "The wait after combat survives a restart"
if ! docker exec --user 1000 "$name" grep --quiet --line-regexp '  transport: raknet' "$geyser_config"; then
  echo "error: Geyser rewrote bedrock.transport in ${geyser_config}, so the restart didn't test a persisted raknet" >&2
  exit 1
fi
echo "Geyser on NetherNet with raknet in its config"
# Removed rather than stopped: a stop waits out the rest of the start, and how
# the server stops was checked above.
docker rm --force --volumes "$name" >/dev/null

echo "smoke test passed"
