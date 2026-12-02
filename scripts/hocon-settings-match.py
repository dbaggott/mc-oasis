"""Check that every setting in a repo HOCON file holds in the file a plugin is running with.

Usage: python3 hocon-settings-match.py <repo file> <live file>

Reads the plain HOCON that Configurate writes and the repo's files are written
in: `key=value`, `key { ... }` and `key=[ ... ]`, `#` comments, quoted or bare
values. No includes, substitutions or dotted keys. A list is one setting,
compared whole, so a list the repo shortens has to be shortened in the live
file too. Prints each setting that doesn't hold and exits 1 if any doesn't.
"""

import re
import sys

TOKEN = re.compile(r'\s*(?:#[^\n]*|"((?:[^"\\]|\\.)*)"|([{}\[\],=:])|([^\s{}\[\],=:"#]+))')


def tokens(text):
    position = 0
    while position < len(text):
        match = TOKEN.match(text, position)
        if not match or match.end() == position:
            if text[position:].strip():
                raise ValueError(f"can't read past offset {position}")
            return
        position = match.end()
        quoted, punctuation, bare = match.groups()
        if quoted is not None:
            yield ("value", quoted)
        elif punctuation:
            yield ("punctuation", punctuation)
        elif bare:
            yield ("value", bare)


def parse(text):
    stream = list(tokens(text))
    index = 0

    def peek():
        return stream[index] if index < len(stream) else ("punctuation", None)

    def take():
        nonlocal index
        index += 1
        return stream[index - 1]

    def value():
        kind, token = take()
        if (kind, token) == ("punctuation", "{"):
            return fields("}")
        if (kind, token) == ("punctuation", "["):
            items = []
            while peek() != ("punctuation", "]"):
                if peek() == ("punctuation", ","):
                    take()
                    continue
                items.append(value())
            take()
            return items
        if kind != "value":
            raise ValueError(f"expected a value, found {token!r}")
        return token

    def fields(closing):
        result = {}
        while peek() != ("punctuation", closing):
            if peek() == ("punctuation", ","):
                take()
                continue
            kind, key = take()
            if kind != "value":
                raise ValueError(f"expected a key, found {key!r}")
            if peek() in (("punctuation", "="), ("punctuation", ":")):
                take()
            result[key] = value()
        if closing is not None:
            take()
        return result

    return fields(None)


def mismatches(repo, live, path=""):
    for key, wanted in repo.items():
        here = f"{path}.{key}" if path else key
        if isinstance(wanted, dict):
            found = live.get(key)
            if not isinstance(found, dict):
                yield f"{here} is missing"
            else:
                yield from mismatches(wanted, found, here)
        elif live.get(key) != wanted:
            yield f"{here} is {live.get(key, '(missing)')}, not {wanted}"


def main():
    repo_file, live_file = sys.argv[1:3]
    with open(repo_file) as repo, open(live_file) as live:
        problems = list(mismatches(parse(repo.read()), parse(live.read())))
    for problem in problems:
        print(f"error: {live_file} {problem}", file=sys.stderr)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
