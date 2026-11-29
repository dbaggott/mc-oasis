"""Copy the SimpleVoice-Geyser jar with /svg pswd's checks before it runs only
when a password was typed.

SvgCommand.sendPasswordSecurityWarning runs before every /svg pswd. It opens
the Bedrock password form when no password was typed, then warns that a typed
password may appear in the server log, then stops the command unless a third
word follows the password: "Please add 'confirm' to the end of the command".
So a Bedrock player who opens the form is warned and told to confirm a
password they never typed. PswdCommand, which the command runs next, already
handles no password itself: the form for a Bedrock player, its usage line for
anyone else.

Two of sendPasswordSecurityWarning's instructions are rewritten so that with no
password it returns true, letting PswdCommand handle it, and with one it skips
the form and keeps the warning and the confirm check:
- `ifnonnull` (the password, to the warning) becomes `ifnull` to the method's
  existing `return true`.
- `invokestatic GeyserHook.isEnabled` becomes `iconst_0; nop; nop`, so the `ifeq`
  after it always skips the form.
PswdCommand's usage line gains the `confirm` the check asks for, and says a
password can't have spaces: the command takes the word after `pswd` as the
password and any word after that as the confirm, so a password with a space is
silently cut to its first word.

Each class's sha256 is pinned: a different SimpleVoice-Geyser fails here, to be
checked for the code its patch rewrites and pinned again, rather than patched
blind.

Usage: patch-simplevoice-geyser.py <SimpleVoice-Geyser.jar> <patched SimpleVoice-Geyser.jar>
"""

import hashlib
import sys
import zipfile


def utf8_constant(text):
    """A CONSTANT_Utf8 constant pool entry: tag 1, the length, then the bytes."""
    data = text.encode()
    return b"\x01" + len(data).to_bytes(2, "big") + data


# Each class as the SimpleVoice-Geyser jar artifacts.lock pins holds it,
# checked to hold its patch's original bytes once, with the bytes they become.
PATCHES = {
    "io/github/theodoremeyer/simplevoicegeyser/spigotmc/impl/SvgCommand.class": (
        "f2521aaaa295ee3dec4daf842b74e815dcddd865c7a042f0741d555c7fba4a80",
        # aload_1; ldc "password"; invokevirtual CommandArgs.get; ifnonnull +32;
        # invokestatic GeyserHook.isEnabled; ifeq +26
        bytes.fromhex("2b 1258 b60086 c70020 b8008a 99001a"),
        # ... ifnull -8 (return true); iconst_0; nop; nop; ifeq +26
        bytes.fromhex("2b 1258 b60086 c6fff8 030000 99001a"),
    ),
    "io/github/theodoremeyer/simplevoicegeyser/core/commands/svg/PswdCommand.class": (
        "38719147b7948d08c2a40f5f5029b678140c1cf7dad75ff081f0ecfcf1aa2499",
        # \u0001 marks where the string concatenation puts each argument.
        utf8_constant("\u0001\u0001Usage: /svg pswd <password>"),
        utf8_constant("\u0001\u0001Usage: /svg pswd <password> confirm. Your password can't have spaces."),
    ),
}


def patch(name, content):
    sha256, original, patched = PATCHES[name]
    digest = hashlib.sha256(content).hexdigest()
    if digest != sha256:
        sys.exit(f"error: {name} has sha256 {digest}, not the {sha256} this patch was written for")
    matches = content.count(original)
    if matches != 1:
        sys.exit(f"error: {name} holds the bytes this patch rewrites {matches} times, not once")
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
    print("SimpleVoice-Geyser's /svg pswd checks run only when a password was typed")


if __name__ == "__main__":
    main(*sys.argv[1:])
