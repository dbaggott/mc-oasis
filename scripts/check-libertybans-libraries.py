"""Check a folder holds exactly the files LibertyBans' loader needs at start.

LibertyBans.jar is a loader: it takes the plugin itself and two libraries from
plugins/LibertyBans/internal/libraries/. It uses a file there without checking
its contents, and downloads its own copy of one it doesn't find by name. So the
names and SHA-512s are checked here, against the ones inside the jar.

The jar lists more libraries under dependencies/, which the loader skips on
Paper because the server has them. The smoke test checks that it still does.

usage: check-libertybans-libraries.py <LibertyBans.jar> <folder>
"""

import hashlib
import pathlib
import sys
import zipfile

LISTS = ("self-implementation", "caffeine", "jakarta")

jar, folder = sys.argv[1], pathlib.Path(sys.argv[2])

expected = {}
with zipfile.ZipFile(jar) as loader:
    for name in LISTS:
        lines = loader.read(f"dependencies/{name}").decode().split()
        if len(lines) != 4:
            sys.exit(f"error: dependencies/{name} in {jar} isn't one group, artifact, version and SHA-512")
        group, artifact, version, sha512 = lines
        expected[f"{group}.{artifact}_{version}.jar"] = sha512.lower()

actual = {path.name: hashlib.sha512(path.read_bytes()).hexdigest() for path in folder.iterdir()}

problems = [f"missing {name}" for name in sorted(expected.keys() - actual.keys())]
problems += [f"unexpected {name}" for name in sorted(actual.keys() - expected.keys())]
problems += [
    f"{name} has SHA-512 {actual[name]}, not {expected[name]}"
    for name in sorted(expected.keys() & actual.keys())
    if actual[name] != expected[name]
]
if problems:
    sys.exit(
        "error: the libertybans-library lines in artifacts.lock don't match LibertyBans.jar:\n  "
        + "\n  ".join(problems)
    )
print(f"LibertyBans' loader has the {len(expected)} files it needs")
