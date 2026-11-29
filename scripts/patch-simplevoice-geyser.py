"""Copy the SimpleVoice-Geyser jar without its /svg pswd warning, and with the
voice page's microphone echo-cancelled.

SvgCommand.sendPasswordSecurityWarning tells every player who runs /svg pswd
that passwords typed into the command may be logged, and to use the command
without arguments on Bedrock. It says so even to a Bedrock player it has just
shown the password form. No setting turns it off, so the call that sends it,
from `aload_3` (the sender) through `invokevirtual Sender.sendMessage`, is
blanked with nops. The `confirm` check after it is left as it is.

The voice page captures the microphone with the browser's echo cancellation
off, in web/js/audio/audio.js, which the plugin serves from the jar, so
everyone hears their own voice back from a player on speakers. It is turned
on, since players' parents may want them on speakers rather than headphones.
Noise suppression and automatic gain control stay off: upstream turned all
three off for a robotic-sounding voice (SimpleVoice-Geyser pull request 52),
and the echo canceller suppresses leftover echo on its own.

Each file's sha256 is pinned: a different SimpleVoice-Geyser fails here, to be
checked for the code each patch expects and pinned again, rather than patched
blind.

Usage: patch-simplevoice-geyser.py <SimpleVoice-Geyser.jar> <patched SimpleVoice-Geyser.jar>
"""

import hashlib
import sys
import zipfile

COMMAND_CLASS = "io/github/theodoremeyer/simplevoicegeyser/spigotmc/impl/SvgCommand.class"
AUDIO_SCRIPT = "web/js/audio/audio.js"

# Each file as the SimpleVoice-Geyser jar artifacts.lock pins holds it, checked
# to hold the code its patch rewrites, with that patch's (original, patched) bytes.
PATCHES = {
    COMMAND_CLASS: (
        "f2521aaaa295ee3dec4daf842b74e815dcddd865c7a042f0741d555c7fba4a80",
        # aload_3; invokestatic SvgCore.getPrefix; invokedynamic
        # makeConcatWithConstants (the warning); invokevirtual Sender.sendMessage
        bytes.fromhex("2d b800a6 ba00a90000 b600ad"),
        bytes(12),
    ),
    AUDIO_SCRIPT: (
        "7cf01bae8da5e8d5f34987a5468cd13493cd74f465d9a83ab1cea82d73014d96",
        b"echoCancellation: false,",
        b"echoCancellation: true,",
    ),
}


def patch(name, content):
    sha256, original, patched = PATCHES[name]
    digest = hashlib.sha256(content).hexdigest()
    if digest != sha256:
        sys.exit(f"error: {name} has sha256 {digest}, not the {sha256} this patch was written for")
    matches = content.count(original)
    if matches != 1:
        sys.exit(f"error: {name} holds the code this patch rewrites {matches} times, not once")
    return content.replace(original, patched)


def main(source, destination):
    with zipfile.ZipFile(source) as jar:
        missing = PATCHES.keys() - set(jar.namelist())
        if missing:
            sys.exit(f"error: the jar has no {', '.join(sorted(missing))}")
        with zipfile.ZipFile(destination, "w") as out:
            for entry in jar.infolist():
                content = jar.read(entry)
                out.writestr(entry, patch(entry.filename, content) if entry.filename in PATCHES else content)
    print("SimpleVoice-Geyser's /svg pswd warning removed, and its voice page's echo cancellation on")


if __name__ == "__main__":
    main(*sys.argv[1:])
