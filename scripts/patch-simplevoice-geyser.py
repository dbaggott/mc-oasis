"""Copy the SimpleVoice-Geyser jar without the warning it gives every /svg pswd.

SvgCommand.sendPasswordSecurityWarning tells every player who runs /svg pswd
that passwords typed into the command may be logged, and to use the command
without arguments on Bedrock. It says so even to a Bedrock player it has just
shown the password form. No setting turns it off, so the call that sends it,
from `aload_3` (the sender) through `invokevirtual Sender.sendMessage`, is
blanked with nops. The `confirm` check after it is left as it is.

The class's sha256 is pinned: a different SimpleVoice-Geyser fails here, to be
checked for the call and pinned again, rather than patched blind.

Usage: patch-simplevoice-geyser.py <SimpleVoice-Geyser.jar> <patched SimpleVoice-Geyser.jar>
"""

import hashlib
import sys
import zipfile

CLASS = "io/github/theodoremeyer/simplevoicegeyser/spigotmc/impl/SvgCommand.class"
# The class in the SimpleVoice-Geyser artifacts.lock pins, checked to hold the call.
CLASS_SHA256 = "f2521aaaa295ee3dec4daf842b74e815dcddd865c7a042f0741d555c7fba4a80"
# aload_3; invokestatic SvgCore.getPrefix; invokedynamic makeConcatWithConstants,
# the warning; invokevirtual Sender.sendMessage
WARNING_CALL = bytes.fromhex("2d b800a6 ba00a90000 b600ad")
NOP = b"\x00"


def main(source, destination):
    with zipfile.ZipFile(source) as jar:
        original = jar.read(CLASS)
        digest = hashlib.sha256(original).hexdigest()
        if digest != CLASS_SHA256:
            sys.exit(f"error: {CLASS} has sha256 {digest}, not the {CLASS_SHA256} this patch was written for")
        matches = original.count(WARNING_CALL)
        if matches != 1:
            sys.exit(f"error: {CLASS} has {matches} copies of the warning's call, not one")
        patched = original.replace(WARNING_CALL, NOP * len(WARNING_CALL))
        with zipfile.ZipFile(destination, "w") as out:
            for entry in jar.infolist():
                out.writestr(entry, patched if entry.filename == CLASS else jar.read(entry))
    print("SimpleVoice-Geyser's /svg pswd warning removed")


if __name__ == "__main__":
    main(*sys.argv[1:])
