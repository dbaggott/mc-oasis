"""Writes the script that tells the voice page's client which plugin build it is.

The SimpleVoice-Geyser jar's own web/index.html sets window.PROJECT_VERSION and
window.BUILD_ID inline, its client sends them when joining, and the server
turns away a client whose version isn't its own. The repo's page replaces that
index.html, so it loads this script instead, taken from the pinned jar so the
two always match.

Usage: svg-client-version.py <SimpleVoice-Geyser jar> <output .js>
"""

import re
import sys
import zipfile

jar, out = sys.argv[1:]
with zipfile.ZipFile(jar) as archive:
    page = archive.read("web/index.html").decode("utf-8")

lines = []
for name in ("PROJECT_VERSION", "BUILD_ID"):
    found = re.search(rf'window\.{name} = "([^"@]+)";', page)
    if not found:
        sys.exit(f"error: the jar's web/index.html sets no window.{name}")
    lines.append(f'window.{name} = "{found.group(1)}";\n')

with open(out, "w", encoding="utf-8") as script:
    script.writelines(lines)
