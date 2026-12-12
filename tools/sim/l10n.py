#!/usr/bin/env python3
"""Resolve a simulator selector from the app's own l10n key, not from a copied string.

Why this exists: the step files used to carry the Arabic and English words of every control
they tapped. Those words are the app's, not the harness's: they live in
flutter_ui/lib/l10n/app_ar.arb and app_en.arb. When a label changed in the app, the harness kept
waiting for the old words and the run failed as if a control had disappeared - a harness defect
reported as an app finding, at the price of an emulator run. A selector now names the key
(confirmTitle), and the words come from the ARB file the app builds from.

What it refuses, on purpose (exit 2, 3, 4 or 5, never a guessed string):
  * a key that is not in the ARB file for that language (2);
  * a key whose value is not a string, or is empty or only whitespace (2, 3);
  * a key whose value is a template with {placeholders} (4). A step cannot know the app's
    arguments - a page count, a model name, a substituted numeral - so it must not invent them.
    Such a selector stays literal in the step, with a comment saying why.
  * an ARB file that is missing or is not valid JSON (5).

Usage:
  python3 tools/sim/l10n.py ar confirmTitle     # the Arabic string
  python3 tools/sim/l10n.py en confirmTitle     # the English string
  python3 tools/sim/l10n.py both confirmTitle   # "ar<TAB>en"
  python3 tools/sim/l10n.py prefix liveErrTimeout --lang en --words 3   # its first 3 words
  python3 tools/sim/l10n.py keys                # every key both files share, one per line

The repository root is found from this file's own path (tools/sim/l10n.py -> repo root), so the
resolver works from any working directory; L10N_ROOT overrides it.
"""
from __future__ import annotations

import argparse
import json
import os
import sys

ARB = os.path.join("flutter_ui", "lib", "l10n", "app_%s.arb")


class Unresolved(Exception):
    """A key that cannot become a selector. Carries the exit code the CLI uses."""

    def __init__(self, code: int, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


def repo_root(explicit: str | None = None) -> str:
    if explicit:
        return explicit
    if os.environ.get("L10N_ROOT"):
        return os.environ["L10N_ROOT"]
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.dirname(os.path.dirname(here))


def load(root: str, lang: str) -> dict:
    path = os.path.join(root, ARB % lang)
    try:
        with open(path, encoding="utf-8") as handle:
            return json.load(handle)
    except OSError as exc:
        raise Unresolved(5, "cannot read %s: %s" % (path, exc.strerror or exc))
    except ValueError as exc:
        raise Unresolved(5, "%s is not valid JSON: %s" % (path, exc))


def value(root: str, lang: str, key: str) -> str:
    """The string the app renders for this key, or Unresolved."""
    data = load(root, lang)
    if key not in data:
        raise Unresolved(2, "%r is not a key in %s" % (key, ARB % lang))
    text = data[key]
    if not isinstance(text, str):
        raise Unresolved(2, "%r in %s is %s, not a string"
                         % (key, ARB % lang, type(text).__name__))
    if not text.strip():
        raise Unresolved(3, "%r is empty in %s" % (key, ARB % lang))
    if "{" in text or "}" in text:
        raise Unresolved(4, "%r in %s is a template (%r): a step has to supply its arguments, so "
                            "this selector stays literal in the step" % (key, ARB % lang, text))
    return text


def prefix(root: str, lang: str, key: str, words: int) -> str:
    """The first `words` words of the string, for a selector that wants a shorter form.

    Some checks assert an ABSENCE ("this completed job must not also show a failure line"), and a
    short selector is the safer one there: a whole sentence with the app's trailing detail would
    miss a screen that shows only its first clause. The words still come from the app, so a
    reworded string carries through; the word count is the only thing the harness states itself,
    and it is stated at the call site.
    """
    if words < 1:
        raise Unresolved(2, "prefix needs at least one word")
    text = value(root, lang, key)
    parts = text.split()
    if words > len(parts):
        raise Unresolved(2, "%r has %d word(s) in %s, fewer than the %d asked for"
                         % (key, len(parts), ARB % lang, words))
    return " ".join(parts[:words])


def emit(root: str, keys: list[str]) -> str:
    """`L10N_<key>_<lang>\\t<value>` for every key, both languages, for the shell registry.

    One call for the whole registry, so sourcing lib.sh costs one python start rather than one per
    selector. A value carrying a newline or a tab is refused (exit 6): the line format would mangle
    it, and a silently truncated selector is worse than a harness that stops.
    """
    lines = []
    for key in keys:
        for lang in ("ar", "en"):
            text = value(root, lang, key)
            if any(ch in text for ch in "\n\r\t"):
                raise Unresolved(6, "%r in %s has a newline or a tab; the shell registry cannot "
                                    "carry it as one line" % (key, ARB % lang))
            lines.append("L10N_%s_%s\t%s" % (key, lang, text))
    return "\n".join(lines)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", choices=("ar", "en", "both", "keys", "prefix", "emit"))
    parser.add_argument("key", nargs="?")
    parser.add_argument("--lang", choices=("ar", "en"), default=None,
                        help="prefix only: which language's string to cut")
    parser.add_argument("--words", type=int, default=None,
                        help="prefix only: how many words to keep")
    parser.add_argument("--keys", nargs="*", default=None,
                        help="emit only: the keys to resolve, in order")
    parser.add_argument("--root", default=None)
    args = parser.parse_args(argv)
    root = repo_root(args.root)

    try:
        if args.what == "keys":
            ar, en = load(root, "ar"), load(root, "en")
            for key in sorted(k for k in ar if not k.startswith("@") and k in en):
                print(key)
            return 0
        if args.what == "emit":
            if not args.keys:
                print("l10n.py emit needs --keys", file=sys.stderr)
                return 64
            print(emit(root, args.keys))
            return 0
        if not args.key:
            print("l10n.py %s needs a key" % args.what, file=sys.stderr)
            return 64
        if args.what == "prefix":
            if not args.lang or not args.words:
                print("l10n.py prefix needs --lang and --words", file=sys.stderr)
                return 64
            print(prefix(root, args.lang, args.key, args.words))
        elif args.what == "both":
            print("%s\t%s" % (value(root, "ar", args.key), value(root, "en", args.key)))
        else:
            print(value(root, args.what, args.key))
    except Unresolved as exc:
        print("l10n: %s" % exc.message, file=sys.stderr)
        return exc.code
    return 0


if __name__ == "__main__":
    sys.exit(main())
