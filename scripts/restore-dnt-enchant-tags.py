"""Put back the vanilla enchantments the enchant disabler's tags drop from DnT's.

The disabler replaces each Dungeons and Taverns enchantment tag it touches with
its own copy, without DnT's own enchantments. A copy made from an older DnT
also drops any vanilla enchantment DnT has added to the tag since. This writes
each such tag into the pack directory as the disabler's values plus those
vanilla enchantments, so only DnT's own enchantments stay out.

The pack overrides the disabler's files, so its directory must sort after the
disabler's pack name.

Usage: restore-dnt-enchant-tags.py <DnT.zip> <disabler.zip> <pack directory>
"""

import json
import pathlib
import sys
import zipfile

TAGS = "data/nova_structures/tags/enchantment/"
DNT_NAMESPACES = ("nova_structures:", "#nova_structures:")


def enchantment_tags(archive):
    return {n for n in archive.namelist() if n.startswith(TAGS) and n.endswith(".json")}


def main(dnt_zip, disabler_zip, pack_dir):
    disabler_name = pathlib.Path(disabler_zip).stem
    pack = pathlib.Path(pack_dir)
    if pack.name <= disabler_name:
        sys.exit(f"error: {pack.name} sorts before {disabler_name}, so the disabler's tags would override it")

    restored = 0
    with zipfile.ZipFile(dnt_zip) as dnt, zipfile.ZipFile(disabler_zip) as disabler:
        dnt_tags = enchantment_tags(dnt)
        for name in sorted(enchantment_tags(disabler) & dnt_tags):
            tag = json.loads(disabler.read(name))
            dropped = [
                v for v in json.loads(dnt.read(name))["values"]
                if not v.startswith(DNT_NAMESPACES) and v not in tag["values"]
            ]
            if not dropped:
                continue
            tag["values"] += dropped
            out = pack / name
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_text(json.dumps(tag, indent=2) + "\n")
            print(f"{pack.name}: {name.removeprefix(TAGS)} gets back {', '.join(dropped)}")
            restored += 1
    if not restored:
        sys.exit(f"error: the enchant disabler's tags drop no vanilla enchantment from DnT's: remove {pack.name}")


if __name__ == "__main__":
    main(*sys.argv[1:])
