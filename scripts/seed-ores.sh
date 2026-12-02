#!/usr/bin/env bash
set -euo pipefail

# Gives each ore feature a random seed of its own, so where ores generate can't
# be worked out from the world seed, which players can crack from where
# structures are. Terrain, structures and every other feature still follow the
# world seed. Run by the image before every start, once the repo's configs are
# copied in.
#
# A world gets its seeds the first time it starts, kept in its folder on the
# world volume: published, they would give ores away as surely as the world
# seed. A world generated without them keeps its vanilla ores, so they never
# change mid-world. They reach the server through the Paper world defaults,
# since a dimension's own config folder can't exist before the dimension does.
#
# Usage: scripts/seed-ores.sh [<world folder> [<Paper world defaults file>]]

world="${1:-/data/${LEVEL:-world}}"
defaults="${2:-/data/config/paper-world-defaults.yml}"
seeds="${world}/ore-seeds.yml"

# fossil_diamonds is the deep fossil with diamond ore in it.
ore_features=(
  ore_ancient_debris_large ore_ancient_debris_small
  ore_coal ore_coal_buried
  ore_copper_large ore_copper_small
  ore_diamond_buried ore_diamond_large ore_diamond_medium ore_diamond_small
  ore_emerald
  ore_gold ore_gold_buried ore_nether_gold
  ore_iron ore_iron_small
  ore_lapis ore_lapis_buried
  ore_quartz
  ore_redstone
  fossil_diamonds
)

if [[ ! -e "$seeds" ]]; then
  if [[ -e "${world}/level.dat" ]]; then
    echo "${world} was generated without ore seeds of its own; its ores stay on the world seed"
    exit 0
  fi
  mkdir -p "$world"
  {
    echo "feature-seeds:"
    echo "  features:"
    for feature in "${ore_features[@]}"; do
      echo "    minecraft:${feature}: $((16#$(od -An -N8 -tx1 -v /dev/urandom | tr -d ' \n')))"
    done
  } >"${seeds}.tmp"
  mv "${seeds}.tmp" "$seeds"
  echo "gave each ore feature a random seed for the new world ${world}"
fi

# Paper saves every default into the file, feature-seeds included, so the
# block it holds is replaced rather than added to.
mkdir -p "$(dirname "$defaults")"
touch "$defaults"
awk '/^feature-seeds:/ { skip = 1; next } skip && /^[^ ]/ { skip = 0 } !skip' "$defaults" >"${defaults}.tmp"
cat "$seeds" >>"${defaults}.tmp"
mv "${defaults}.tmp" "$defaults"
