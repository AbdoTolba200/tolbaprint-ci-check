#!/usr/bin/env python3
"""Fail when a refusal key the host can emit has no Arabic or English wording on the screen side.

Why this exists. The validators emit a reason as a key plus params, and the screen words it in
the language on screen. A key with no wording reaches the person as a raw token such as
COPIES_ABOVE_MAX. Tests on the Kotlin side check the key's shape and cannot fail on that.
This reads the keys out of the Kotlin sources and the wording out of the Dart table, and fails by
key name for any key with no non-empty `ar` or `en` entry. It runs before any compile.

What it proves: every key literal it finds in the places listed below has an entry with both
languages in flutter_ui/lib/src/models/refusal_vocabulary.dart, and every entry there is a key the
host can emit (a stale entry is reported too). It prints how many keys it found and where.

What it does NOT prove:
  * Only key LITERALS are read. A key built by concatenation or a template is not seen. The script
    greps the reason position of each constructor and fails if it is anything other than a plain
    literal or one of the names in ALLOWED_DYNAMIC below, so a new dynamic reason has to be added
    here on purpose, with a reason.
  * Only the constructors and files listed in SOURCES are read. A refusal built elsewhere is not seen.
  * That the wording is correct, natural Arabic, or uses its params. Native review is a person's job.
  * That the screen actually calls the table. That is the Flutter tests' job.
"""

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main/java/com/mtolba/printerhubpro"
TABLE = ROOT / "flutter_ui/lib/src/models/refusal_vocabulary.dart"

# file -> (pattern, what it matches). Group 1 is the key, or the whole argument when checking dynamics.
SOURCES = {
    MAIN / "printing/PrintSettingsValidation.kt": ["violation", "pagerange"],
    MAIN / "printing/PresetValidator.kt": ["violation", "reasonvar", "listadd", "constant", "refused"],
    MAIN / "printing/NamedPresets.kt": ["violation"],
    MAIN / "printing/SubmitRefusalVocabulary.kt": ["vocabpair"],
    MAIN / "repo/PrinterRepository.kt": ["refused"],
}

# The argument in the reason position that is allowed to be a name and not a literal, and why.
ALLOWED_DYNAMIC = {
    "problem.code": "PageRangeProblem.code: the codes are literals in PageRangeProblem(...) and are read",
    "rangeProblem.code": "PageRangeProblem.code: the codes are literals in PageRangeProblem(...) and are read",
    "first.reason": "forwards a JobSettingViolation.reason, which is read where it is built",
    "it.reason": "forwards a PresetAdjustment.reason, which is read where it is built",
}

# Keys the SCREEN composes itself, with no host source behind them. They are in the table on purpose and
# are not stale entries. Adding one here is a deliberate act, like adding a dynamic reason above.
DART_ONLY = {
    "SETUP_VALUE_NOT_OFFERED": "setup_validation.dart: a draft value the printer's own option list does not offer",
}

KEY = r'"([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*)"'
PATTERNS = {
    "violation": re.compile(r'(?:PrintSettingViolation|JobSettingViolation)\(\s*"[^"]*"\s*,\s*([^,)]+)', re.S),
    "pagerange": re.compile(r'PageRangeProblem\(\s*([^,)]+)', re.S),
    "reasonvar": re.compile(r'\breason\s*=\s*([^\n,)]+)'),
    "listadd": re.compile(r'\badd\(\s*(' + KEY + r')\s*\)'),
    "constant": re.compile(r'\bCHANGED_REASON\s*=\s*([^\n]+)'),
    "refused": re.compile(r'JobSettingsRefused\(\s*[^,]+,\s*([^)\n]+)'),
    # The submit refusal's table: "CODE" to listOf(...) or to emptyList().
    "vocabpair": re.compile(r'"([A-Z][A-Z0-9_]*)"\s+to\s+(?:listOf|emptyList)'),
}


def literal(arg: str):
    m = re.fullmatch(r'\s*' + KEY + r'(?::.*)?\s*', arg.strip().rstrip(')').strip())
    if m:
        return m.group(1)
    m = re.match(r'\s*"([A-Z][A-Z0-9_]*)(?::[^"]*)?"', arg)
    return m.group(1) if m else None


def read_keys():
    keys = {}
    problems = []
    for path, kinds in SOURCES.items():
        text = path.read_text(encoding="utf-8")
        for kind in kinds:
            for m in PATTERNS[kind].finditer(text):
                arg = m.group(1).strip()
                line = text.count("\n", 0, m.start()) + 1
                where = f"{path.relative_to(ROOT)}:{line}"
                if kind in ("listadd", "vocabpair"):
                    keys.setdefault(m.group(2 if kind == "listadd" else 1), []).append(where)
                    continue
                if arg.startswith("val "):
                    # A declaration (`val code: String`, `val reason: String`), not a reason.
                    continue
                k = literal(arg)
                if k is None:
                    name = arg.strip().rstrip(")").strip()
                    if name in ALLOWED_DYNAMIC:
                        continue
                    problems.append(f"{where}: reason is not a plain key literal: {arg!r}")
                else:
                    keys.setdefault(k, []).append(where)
    return keys, problems


def read_table():
    text = TABLE.read_text(encoding="utf-8")
    start = text.index("kRefusalWording")
    entries = {}
    for m in re.finditer(r"'([A-Z][A-Z0-9_]*)'\s*:\s*\{(.*?)\n  \},", text[start:], re.S):
        body = m.group(2)
        langs = {}
        for lang in ("ar", "en"):
            lm = re.search(r"'" + lang + r"'\s*:\s*(?:'((?:[^'\\]|\\.)*)'|\"((?:[^\"\\]|\\.)*)\")", body)
            langs[lang] = (lm.group(1) or lm.group(2) or "").strip() if lm else ""
        entries[m.group(1)] = langs
    return entries


def main() -> int:
    keys, problems = read_keys()
    table = read_table()
    missing = []
    for k in sorted(keys):
        for lang in ("ar", "en"):
            if not table.get(k, {}).get(lang):
                missing.append(f"{k}: no {lang} wording  (emitted at {keys[k][0]})")
    stale = [
        f"{k}: in the table, but no host source emits it"
        for k in sorted(table)
        if k not in keys and k not in DART_ONLY
    ]
    print(f"read {len(keys)} distinct refusal keys from {len(SOURCES)} Kotlin files; "
          f"the Dart table has {len(table)} entries, {len(DART_ONLY)} of them composed by the screen.")
    for line in problems + missing + stale:
        print("FAIL " + line)
    if problems or missing or stale:
        return 1
    print("every key the host can emit has Arabic and English wording.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
