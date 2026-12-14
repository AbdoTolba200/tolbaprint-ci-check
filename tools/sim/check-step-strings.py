#!/usr/bin/env python3
"""Check every selector string in the simulator step files against the strings the app can render.

Why this exists: four runs in a row were lost to the same defect in four places - a step waiting for
a screen the app does not build ("Advanced sections"), or for a title the share path never shows
("Document preview"), or typing into a node that cannot take a tap ("IP or hostname" inside a
subtitle). Each cost an emulator run to discover. This turns that class into a static finding with a
file and a line, the way check-claims.py does for citations.

What it checks:
  * every string a step waits for, taps, or requires is a substring of some string the app can
    render - the corpus is every value in the app's ARB files plus every string literal in the
    app's Dart sources (l10n lookups resolve to ARB values, and the screens carry their own small
    string maps, so both are needed);
  * every selector a step names by l10n key ($L10N_<key>_ar / $L10N_<key>_en, or an
    _l10n_assign line) resolves in both languages from the ARB files, is not empty, and is not a
    template with placeholders the step cannot fill (tools/sim/l10n.py owns those rules);
  * the shell's key registry in tools/sim/lib.sh matches the keys the steps name, so a step cannot
    read an unset variable and a dead key cannot hide in the list (tools/sim/l10n-registry.py);
  * nothing else.

What it does NOT check, and says so in the summary rather than implying otherwise:
  * whether a node that carries the string is clickable. That depends on the widget tree at runtime
    (a subtitle and a field label can hold the same words), so it stays a runtime question - the
    harness answers it by preferring clickable matches, and run 44 is why;
  * whether a screen is reachable in the order the step walks it. The corpus proves a string exists
    somewhere in the app, not that the step's route reaches it;
  * strings the app renders from the Android framework or from Flutter's own widgets rather than
    from its own sources. A step that waits for one of those is reported as unchecked, by name.

Usage: python3 tools/sim/check-step-strings.py [--root .] [--verbose]
Exit 0 when every selector resolves, 1 when any does not.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import l10n  # noqa: E402  (the resolver the harness itself uses; one set of rules, not two)

ARB_DIR = os.path.join("flutter_ui", "lib", "l10n")
DART_ROOT = os.path.join("flutter_ui", "lib")
STEP_DIR = os.path.join("tools", "sim", "steps")

# A selector is one of these calls, with the argument that becomes a text match. The two-argument
# helpers take an Arabic string and an English one.
ONE_ARG = re.compile(r'\b(wait_text|has_text|tap_any|tap_exact)\s+"([^"$]+)"')
TWO_ARG = re.compile(r'\b(require_text|tap_label|tap_label_scrolling)\s+\S+\s+"([^"$]+)"\s+"([^"$]+)"')
# tap_scrolling takes the Arabic and the English label in one call, so every literal on the line is
# a selector. Without this the second one would go unchecked, which is how six strings dropped out of
# the count when the setup and preview controls started being scrolled to.
VARARG = re.compile(r'\b(tap_scrolling)\s+((?:"[^"$]+"\s*)+)')
# reach_control takes four arguments: the step, a plain-language description of the control, then the
# Arabic and the English label. Only the last two are selectors - the description is the harness's own
# prose and would be a false failure if it were checked. Without this the labels handed to the scroll
# helper dropped out of the count entirely: repeat-print's copies step moved onto reach_control and
# its two strings silently stopped being checked, which is the same hole VARARG was added for.
REACH = re.compile(r'\b(reach_control)\s+\S+\s+"[^"]*"\s+"([^"$]+)"(?:\s+"([^"$]+)")?')
RAW_TAP = re.compile(r'\bui\s+tap-(?:text|desc)\s+"([^"$]+)"')

# A selector named by l10n key, and the assignments that fill the shell variables. The words are
# the app's own: these are checked by resolving the key, not by looking for a substring.
KEYED = re.compile(r"\$L10N_([A-Za-z][A-Za-z0-9]*)_(ar|en)\b")
ASSIGN = re.compile(r"_l10n_assign(?:_prefix)?\s+(\w+)\s+(ar|en)\s+(\w+)(?:\s+(\d+))?\s*$")

DART_LITERAL = re.compile(r"'([^'\\\n]{1,300})'|\"([^\"\\\n]{1,300})\"")

# Strings a step may legitimately wait for that the app does not draw itself, with the reason.
# They are reported as unchecked, never as passes: this checker can say "not the app's string", it
# cannot say the screen is right.
FRAMEWORK = {
    "Dismiss": "Flutter's modal barrier label",
    "Scrim": "Flutter's modal barrier label",
    "Open navigation menu": "Flutter's own drawer button label",
    "فتح القائمة": "Flutter's own drawer button label",
    "While using the app": "the Android permission dialog, which the OS draws",
    "أثناء استخدام التطبيق": "the Android permission dialog, which the OS draws",
    "Only this time": "the Android permission dialog, which the OS draws",
    "Allow all": "the Android permission dialog, which the OS draws",
    "السماح للكل": "the Android permission dialog, which the OS draws",
    "Switch to text input mode": "Flutter's Material time picker, which the framework draws",
    "التبديل إلى وضع إدخال النص": "Flutter's Material time picker, which the framework draws",
    "OK": "Flutter's Material dialog button, which the framework draws",
    "حسنًا": "Flutter's Material dialog button, which the framework draws",
}

PLACEHOLDER = re.compile(r"\{[^}]*\}")


def arb_strings(root: str) -> set[str]:
    out: set[str] = set()
    directory = os.path.join(root, ARB_DIR)
    if not os.path.isdir(directory):
        return out
    for name in sorted(os.listdir(directory)):
        if not name.endswith(".arb"):
            continue
        with open(os.path.join(directory, name), encoding="utf-8") as handle:
            for value in json.load(handle).values():
                if isinstance(value, str):
                    out.add(value)
    return out


def with_placeholder_fragments(strings: set[str]) -> set[str]:
    """Add the literal parts of every templated string.

    "صفحة {current} من {total}" renders as "صفحة 1 من 3", so a step that waits for "صفحة 1" is
    waiting for a fragment the template can produce. Splitting on the placeholders keeps that
    checkable instead of reporting a false failure.
    """
    out = set(strings)
    for value in strings:
        if "{" in value:
            # The template with every placeholder filled in with 1, so a step that waits for a
            # concrete rendering ("صفحة 1", the first page of a one-page document) resolves against
            # the template that produces it. This is a rendering, not a claim about the app: the
            # number a real document shows is the app's business.
            out.add(PLACEHOLDER.sub("1", value))
            for part in PLACEHOLDER.split(value):
                if len(part.strip()) >= 3:
                    out.add(part)
    return out


def dart_strings(root: str) -> set[str]:
    out: set[str] = set()
    base = os.path.join(root, DART_ROOT)
    for directory, _, files in os.walk(base):
        for name in files:
            if not name.endswith(".dart"):
                continue
            with open(os.path.join(directory, name), encoding="utf-8") as handle:
                for match in DART_LITERAL.finditer(handle.read()):
                    text = match.group(1) or match.group(2) or ""
                    if text:
                        out.add(text)
    return out


def selectors(path: str) -> list[tuple[int, str, str]]:
    """(line, call, selector) for every text a step waits for, taps or requires."""
    found: list[tuple[int, str, str]] = []
    with open(path, encoding="utf-8") as handle:
        for number, line in enumerate(handle, start=1):
            if line.lstrip().startswith("#"):
                continue
            for call, text in ONE_ARG.findall(line):
                found.append((number, call, text))
            for call, arabic, english in TWO_ARG.findall(line):
                found.append((number, call, arabic))
                found.append((number, call, english))
            for call, blob in VARARG.findall(line):
                for text in re.findall(r'"([^"$]+)"', blob):
                    found.append((number, call, text))
            for call, arabic, english in REACH.findall(line):
                found.append((number, call, arabic))
                if english:
                    found.append((number, call, english))
            for text in RAW_TAP.findall(line):
                found.append((number, "ui tap", text))
    return found


def resolves(selector: str, corpus: set[str], folded: str) -> bool:
    if selector in FRAMEWORK:
        return True
    if selector.lower() in folded:
        return True
    return any(selector.lower() in value.lower() for value in corpus)


def registry_module(root: str):
    """tools/sim/l10n-registry.py, loaded by path (its name is not an importable identifier)."""
    import importlib.util
    path = os.path.join(root, "tools", "sim", "l10n-registry.py")
    spec = importlib.util.spec_from_file_location("l10n_registry", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def check_keys(root: str, files: list[str]) -> tuple[int, list[str]]:
    """Resolve every l10n key a step names. Returns (references checked, failures)."""
    checked = 0
    failures: list[str] = []
    for name in files:
        path = os.path.join(root, STEP_DIR, name)
        with open(path, encoding="utf-8") as handle:
            for number, line in enumerate(handle, start=1):
                if line.lstrip().startswith("#"):
                    continue
                for key, lang in KEYED.findall(line):
                    checked += 1
                    try:
                        l10n.value(root, lang, key)
                    except l10n.Unresolved as exc:
                        failures.append("%s:%d l10n key %r (%s): %s"
                                        % (name, number, key, lang, exc.message))
                for var, lang, key, words in ASSIGN.findall(line):
                    checked += 1
                    try:
                        if words:
                            l10n.prefix(root, lang, key, int(words))
                        else:
                            l10n.value(root, lang, key)
                    except l10n.Unresolved as exc:
                        failures.append("%s:%d %s <- %r (%s): %s"
                                        % (name, number, var, key, lang, exc.message))
    return checked, failures


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=".")
    parser.add_argument("--verbose", action="store_true",
                        help="print every selector that resolved, not only the failures")
    args = parser.parse_args(argv)

    root = args.root
    corpus = with_placeholder_fragments(arb_strings(root) | dart_strings(root))
    if not corpus:
        print("no app strings found under %s; run this from the repository root" % root,
              file=sys.stderr)
        return 2
    # One folded blob makes the substring test cheap: the corpus is small enough to join.
    folded = "\n".join(value.lower() for value in corpus)

    steps = os.path.join(root, STEP_DIR)
    files = sorted(name for name in os.listdir(steps) if name.endswith(".sh"))
    checked = 0
    unchecked: list[str] = []
    failures: list[tuple[str, int, str, str]] = []
    # The harness's own fixture names: the app renders them because it was handed the file, so the
    # corpus cannot contain them and they are not a claim about the app.
    fixtures = set()
    fixture_dir = os.path.join(root, "tools", "sim", "fixtures")
    if os.path.isdir(fixture_dir):
        fixtures = set(os.listdir(fixture_dir))
    # The harness renames a fixture when it pushes it (/sdcard/Download/tolba-sim.pdf), and the app
    # renders that name because it was handed the file. Those names are data, not app strings.
    common = os.path.join(root, "tools", "sim", "steps", "_common.sh")
    if os.path.isfile(common):
        with open(common, encoding="utf-8") as handle:
            for match in re.finditer(r'^[A-Z_]*REMOTE="([^"]+)"', handle.read(), re.MULTILINE):
                fixtures.add(os.path.basename(match.group(1)))

    for name in files:
        path = os.path.join(steps, name)
        for line, call, text in selectors(path):
            if text in FRAMEWORK:
                unchecked.append("%s:%d %s %r (%s)" % (name, line, call, text, FRAMEWORK[text]))
                continue
            if text in fixtures:
                unchecked.append("%s:%d %s %r (a fixture the harness pushes; the app renders it "
                                 "because it was handed the file)" % (name, line, call, text))
                continue
            checked += 1
            if resolves(text, corpus, folded):
                if args.verbose:
                    print("ok   %s:%d %s %r" % (name, line, call, text))
            else:
                failures.append((name, line, call, text))

    keyed, key_failures = check_keys(root, files)
    for message in key_failures:
        print("FAIL %s" % message)
    stale_ok, stale_message = registry_module(root).check(root)
    if not stale_ok:
        print("FAIL %s" % stale_message)

    for name, line, call, text in failures:
        print("FAIL %s:%d %s %r is not a substring of any string the app can render"
              % (name, line, call, text))

    print()
    print("checked %d literal selector string(s) in %d step file(s) against %d app string(s); "
          "%d unresolved; %d unchecked; %d l10n-keyed selector reference(s) resolved, %d unresolved"
          % (checked, len(files), len(corpus), len(failures), len(unchecked),
             keyed, len(key_failures)))
    for note in unchecked:
        print("  unchecked: %s" % note)
    print("not checked, by design: whether a node carrying the string takes a tap (a runtime "
          "question - the harness prefers clickable matches), and whether the step's route reaches "
          "the screen at all (the corpus proves the string exists somewhere in the app). Of %d "
          "selector string(s) seen, %d resolved, %d were external and are listed above, %d did not "
          "resolve. A keyed selector is the app's own string, so it cannot drift from a label "
          "change; it still says nothing about whether the control is on the screen."
          % (checked + len(unchecked), checked - len(failures), len(unchecked),
             len(failures)))
    return 1 if (failures or key_failures or not stale_ok) else 0


if __name__ == "__main__":
    sys.exit(main())
