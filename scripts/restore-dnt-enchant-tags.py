"""Put back the vanilla enchantments DnT has added to tags the enchant disabler replaces.

The disabler replaces each Dungeons and Taverns enchantment tag it touches with
its own copy: DnT's values without DnT's own enchantments, some swapped for
vanilla ones. A copy made from an older DnT also lacks any vanilla enchantment
DnT has added to the tag since. This writes each such tag into the pack
directory as the disabler's values plus those vanilla enchantments.

A missing reference to a tag the disabler also replaces is one it dropped on
purpose. A missing reference to any other tag stops the build: whether that tag
holds DnT's own enchantments is for whoever bumps DnT to decide.

The pack overrides the disabler's files, so its directory must sort after the
disabler's pack name.

Usage: restore-dnt-enchant-tags.py <DnT.zip> <disabler.zip> <pack directory>
"""

import json
import pathlib
import sys
import zipfile

TAGS = "data/nova_structures/tags/enchantment/"


def enchantment_tags(archive):
    return {n for n in archive.namelist() if n.startswith(TAGS) and n.endswith(".json")}


def tag_file(reference):
    """The file in a zip that defines the tag `#nova_structures:<path>`."""
    return TAGS + reference.removeprefix("#nova_structures:") + ".json"


def entry_id(value):
    """A tag value is an ID or reference, or an object naming one in `id`."""
    return value["id"] if isinstance(value, dict) else value


def main(dnt_zip, disabler_zip, pack_dir):
    disabler_name = pathlib.Path(disabler_zip).stem
    pack = pathlib.Path(pack_dir)
    if pack.name <= disabler_name:
        sys.exit(f"error: {pack.name} sorts before {disabler_name}, so the disabler's tags would override it")

    restored = 0
    with zipfile.ZipFile(dnt_zip) as dnt, zipfile.ZipFile(disabler_zip) as disabler:
        replaced = enchantment_tags(disabler)
        for name in sorted(replaced & enchantment_tags(dnt)):
            tag = json.loads(disabler.read(name))
            kept = {entry_id(v) for v in tag["values"]}
            missing = [v for v in json.loads(dnt.read(name))["values"] if entry_id(v) not in kept]
            references = [
                entry_id(v) for v in missing
                if entry_id(v).startswith("#") and tag_file(entry_id(v)) not in replaced
            ]
            if references:
                sys.exit(f"error: DnT's {name} references {', '.join(references)}, which the enchant disabler's "
                         f"copy lacks: check whether it holds DnT enchantments, then restore it here or leave it out")
            dropped = [v for v in missing if entry_id(v).startswith("minecraft:")]
            if not dropped:
                continue
            tag["values"] += dropped
            out = pack / name
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_text(json.dumps(tag, indent=2) + "\n")
            print(f"{pack.name}: {name.removeprefix(TAGS)} gets back {', '.join(map(entry_id, dropped))}")
            restored += 1
    if not restored:
        sys.exit(f"error: the enchant disabler's tags lack no vanilla enchantment DnT's have: remove {pack.name}")


if __name__ == "__main__":
    main(*sys.argv[1:])
