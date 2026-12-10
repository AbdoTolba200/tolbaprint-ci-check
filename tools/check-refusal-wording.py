#!/usr/bin/env python3
"""Fail when a refusal key the host can emit has no Arabic or English wording on the screen side.

Why this exists. The validators emit a reason as a key plus params, and the screen words it in
the language on screen. A key with no wording reaches the person as a raw token such as
COPIES_ABOVE_MAX. Tests on the Kotlin side check the key's shape and cannot fail on that.
This reads the keys out of the Kotlin sources and the wording out of the Dart table, and fails by
key name for any key with no non-empty `ar` or `en` entry. It runs before any compile.

How a reason is read. Every constructor listed in SOURCES is parsed argument by argument, so a params
map with commas in it cannot confuse the reader. The reason argument must be one of:
  * a key literal ("COPIES_ABOVE_MAX");
  * `x.reason`, where `x` is declared as a violation type - the key then arrives from the validator
    that built it, and it is already in the set because the validator's own construction sites are
    read here. The type is resolved from the enclosing function's parameter list or a `val x: T`;
  * one of the named forwards in ALLOWED_DYNAMIC, each with its reason written beside it.
Anything else is a failure that names the file and line, because a reason the reader cannot follow is
a key nobody can prove has wording.

What it proves: every key it finds has an entry with both languages in
flutter_ui/lib/src/models/refusal_vocabulary.dart, and every entry there is a key the host can emit
(a stale entry is reported too). It prints how many keys it found and where. It runs its own self-test
first, so a green run also proves the reader still fails on a key it cannot follow.

What it does NOT prove:
  * Only the constructors and files listed in SOURCES are read. A refusal built elsewhere is not seen.
  * A key built by concatenation inside a violation's own construction site is caught, but a key built
    by concatenation and passed as `x.reason` from an object this script cannot type is not followed.
  * That the wording is correct, natural Arabic, or uses its params. Native review is a person's job.
  * That the screen actually calls the table. That is the Flutter tests' job.
"""

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main/java/com/mtolba/printerhubpro"
TABLE = ROOT / "flutter_ui/lib/src/models/refusal_vocabulary.dart"

# file -> the readers applied to it. A reader is a constructor pattern or a small scan.
SOURCES = {
    MAIN / "printing/PrintSettingsValidation.kt": ["violation", "pagerange"],
    MAIN / "printing/PresetValidator.kt": ["violation", "reasonvar", "listadd", "constant", "refused"],
    MAIN / "printing/NamedPresets.kt": ["violation"],
    MAIN / "printing/SubmitRefusalVocabulary.kt": ["vocabpair"],
    MAIN / "repo/PrinterRepository.kt": ["refused"],
    MAIN / "data/PrinterPresetStore.kt": ["requiremsg"],
    # 50.85: the rest of the host's own refusals, one reader per shape they are written in.
    MAIN / "printing/TolbaPrintDocumentAdapter.kt": ["requiremsg"],
    MAIN / "printing/PageRotation.kt": ["requiremsg"],
    MAIN / "printing/AndroidPrintDispatcher.kt": ["errormsg"],
    MAIN / "printing/PrintFlowController.kt": ["fieldmsg"],
    MAIN / "FlutterFrontendActivity.kt": ["errormsg"],
    MAIN / "MainActivity.kt": ["errormsg", "fieldmsg"],
}

# Constructors whose second argument is the reason, and whose first is the field. PageRangeProblem is
# the other way round: its first argument is the code.
CONSTRUCTORS = {
    "violation": (re.compile(r'(?:PrintSettingViolation|JobSettingViolation)\s*\('), 1),
    "pagerange": (re.compile(r'PageRangeProblem\s*\('), 0),
    "refused": (re.compile(r'JobSettingsRefused\s*\('), 1),
}

# The argument in the reason position that is allowed to be a name and not a literal, and why.
ALLOWED_DYNAMIC = {
    "problem.code": "PageRangeProblem.code: the codes are literals in PageRangeProblem(...) and are read",
    "rangeProblem.code": "PageRangeProblem.code: the codes are literals in PageRangeProblem(...) and are read",
    "first.reason": "forwards a JobSettingViolation.reason, which is read where it is built",
    "it.reason": "forwards a PresetAdjustment.reason, which is read where it is built",
}

# Types whose `.reason` is a refusal key this script has already collected from their construction
# sites. A type whose name ends in `Violation` is accepted too: the family is what makes it a key.
VIOLATION_TYPES = ("JobSettingViolation", "PrintSettingViolation")

# Keys the SCREEN composes itself, with no host source behind them. They are in the table on purpose and
# are not stale entries. Adding one here is a deliberate act, like adding a dynamic reason above.
DART_ONLY = {
    "SETUP_VALUE_NOT_OFFERED": "setup_validation.dart: a draft value the printer's own option list does not offer",
}

KEY = r'"([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*)"'
SCANS = {
    "reasonvar": re.compile(r'\breason\s*=\s*([^\n,)]+)'),
    "listadd": re.compile(r'\badd\(\s*(' + KEY + r')\s*\)'),
    "constant": re.compile(r'\bCHANGED_REASON\s*=\s*([^\n]+)'),
    "vocabpair": re.compile(r'"([A-Z][A-Z0-9_]*)"\s+to\s+(?:listOf|emptyList)'),
    # 50.95: `require(...) { "KEY" }` - a precondition whose message is the refusal a caller sees.
    # 50.85: a precondition whose message is the refusal a caller sees. `check` is `require` that
    # throws IllegalStateException, so both read the same way.
    "requiremsg": re.compile(r'(?:require|check)\([^\n]*\)\s*\{\s*("[A-Z][A-Z0-9_]*(?:_[A-Z0-9]+)*")'),
    # 50.85: `error("KEY")` - a thrown message that is a refusal key.
    "errormsg": re.compile(r'\berror\(\s*("[A-Z][A-Z0-9_]*(?:_[A-Z0-9]+)*")\s*\)'),
    # 50.85: a refusal carried in a state field, `error = "KEY"`.
    "fieldmsg": re.compile(r'\b\w*[Ee]rror\s*=\s*("[A-Z][A-Z0-9_]*(?:_[A-Z0-9]+)*")'),
}


def call_args(text, open_idx):
    """Split the argument list whose '(' is at open_idx into top-level arguments.

    Strings, including raw strings and escapes, are skipped so a comma inside one cannot split an
    argument, and nested calls are counted so a params map's commas stay inside its own argument.
    """
    args, depth, start, i, n = [], 1, open_idx + 1, open_idx + 1, len(text)
    while i < n:
        c = text[i]
        if text[i:i + 3] == '"""':
            j = text.find('"""', i + 3)
            i = n if j < 0 else j + 3
            continue
        if c in '"\'':
            q = c
            i += 1
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == q:
                    i += 1
                    break
                i += 1
            continue
        if c in '([{':
            depth += 1
        elif c in ')]}':
            depth -= 1
            if depth == 0:
                args.append(text[start:i].strip())
                return [a for a in args if a]
        elif c == ',' and depth == 1:
            args.append(text[start:i].strip())
            start = i + 1
        i += 1
    return [a for a in args if a]


def declared_type(text, pos, receiver):
    """The declared type of [receiver] in the enclosing function's parameters, or from `val x: T`."""
    for m in reversed(list(re.finditer(r'\bfun\s+(?:<[^>]*>\s*)?\w+\s*\(', text[:pos]))):
        for arg in call_args(text, m.end() - 1):
            mm = re.match(r'(?:@\w+\s+)*%s\s*:\s*([\w.]+)' % re.escape(receiver), arg.strip())
            if mm:
                return mm.group(1).split('.')[-1]
    for m in reversed(list(re.finditer(r'\bval\s+%s\s*:\s*([\w.]+)' % re.escape(receiver), text[:pos]))):
        return m.group(1).split('.')[-1]
    return None


def literal(arg):
    """The key when the whole argument is one string literal, else None.

    The whole argument matters: `"SCALING_" + mode` starts with a key-shaped literal and is not a key,
    so a prefix match here is how a concatenated reason would slip through.
    """
    m = re.fullmatch(r'\s*"([A-Z][A-Z0-9_]*)(?::[^"]*)?"\s*', arg.strip())
    return m.group(1) if m else None


def read_reason(text, pos, arg, where, keys):
    """Classify one reason argument. Returns a problem string, or None."""
    if arg.startswith("val "):
        return None  # a declaration, not a reason
    k = literal(arg)
    if k is not None:
        keys.setdefault(k, []).append(where)
        return None
    name = arg.strip().rstrip(")").strip()
    if name in ALLOWED_DYNAMIC:
        return None
    m = re.fullmatch(r'([A-Za-z_]\w*)\.reason', name)
    if m:
        receiver = m.group(1)
        t = declared_type(text, pos, receiver)
        if t is None:
            return (f"{where}: {name} reads .reason off {receiver!r} and this script cannot tell what "
                    f"type it is, so the key behind it cannot be traced. Declare the type or use a literal.")
        if t in VIOLATION_TYPES or t.endswith("Violation"):
            return None  # the keys come from that type's construction sites, read above
        return (f"{where}: {name} reads .reason off {receiver!r}, which is a {t}, not a validator "
                f"violation, so it is not a refusal key this script can vouch for.")
    return f"{where}: reason is not a plain key literal: {arg!r}"


def scan(sources):
    """sources: list of (label, text, kinds). Returns (keys, problems)."""
    keys, problems = {}, []
    for label, text, kinds in sources:
        for kind in kinds:
            if kind in CONSTRUCTORS:
                pattern, reason_index = CONSTRUCTORS[kind]
                for m in pattern.finditer(text):
                    args = call_args(text, m.end() - 1)
                    line = text.count("\n", 0, m.start()) + 1
                    where = f"{label}:{line}"
                    if len(args) <= reason_index:
                        continue
                    p = read_reason(text, m.start(), args[reason_index], where, keys)
                    if p:
                        problems.append(p)
            else:
                for m in SCANS[kind].finditer(text):
                    line = text.count("\n", 0, m.start()) + 1
                    where = f"{label}:{line}"
                    if kind == "vocabpair":
                        keys.setdefault(m.group(1), []).append(where)
                        continue
                    if kind == "listadd":
                        keys.setdefault(m.group(2), []).append(where)
                        continue
                    p = read_reason(text, m.start(), m.group(1).strip(), where, keys)
                    if p:
                        problems.append(p)
    return keys, problems


def read_table(text):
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


def check(sources, table_text):
    keys, problems = scan(sources)
    table = read_table(table_text)
    missing = []
    for k in sorted(keys):
        for lang in ("ar", "en"):
            if not table.get(k, {}).get(lang):
                missing.append(f"{k}: no {lang} wording  (emitted at {keys[k][0]})")
    stale = [f"{k}: in the table, but no host source emits it" for k in sorted(table)
             if k not in keys and k not in DART_ONLY]
    return keys, table, problems + missing + stale


SELFTEST_TABLE = '''
const Map<String, Map<String, String>> kRefusalWording = {
  'COPIES_AT_LEAST_ONE': {
    'ar': 'نسخة واحدة على الأقل.',
    'en': 'At least one copy.',
  },
  'HALF_WORDED': {
    'ar': 'نصف.',
    'en': '',
  },
};
'''

SELFTEST_KOTLIN = '''
package fake

fun a() {
    add(PrintSettingViolation("copies", "COPIES_AT_LEAST_ONE", mapOf("min" to "1", "max" to "9")))
}

fun b(v: String) {
    add(PrintSettingViolation("copies", v))
}

private fun settingsRefused(violation: JobSettingViolation): Nothing =
    throw JobSettingsRefused(violation.field, violation.reason, violation.params)

private fun other(x: String) = throw JobSettingsRefused("scaling", x.reason)

private fun cat(m: String) = throw JobSettingsRefused("scaling", "SCALING_" + m)

fun d() {
    add(PrintSettingViolation("quality", "HALF_WORDED"))
}
'''


def selftest():
    """Prove the reader still fails on the things it is meant to fail on, before trusting a green."""
    label = "selftest.kt"
    keys, problems = scan([(label, SELFTEST_KOTLIN, ["violation", "refused"])])
    bad = []
    if "COPIES_AT_LEAST_ONE" not in keys:
        bad.append("did not read the literal key next to a params map with commas")
    if len(problems) != 3:
        bad.append(f"expected 3 unreadable reasons, got {len(problems)}: {problems}")
    else:
        joined = " | ".join(problems)
        for needle in ("is not a plain key literal: 'v'", "which is a String", "SCALING_"):
            if needle not in joined:
                bad.append(f"a failure did not name what was wrong: {needle}")
    _, table, failures = check([(label, SELFTEST_KOTLIN, ["violation", "refused"])], SELFTEST_TABLE)
    if not any("HALF_WORDED: no en wording" in f for f in failures):
        bad.append("did not report a key that has ar but no en")
    if any("COPIES_AT_LEAST_ONE" in f for f in failures):
        bad.append("reported a key the sources do emit as a failure: " +
                   " | ".join(f for f in failures if "COPIES_AT_LEAST_ONE" in f))
    if bad:
        for b in bad:
            print("SELFTEST FAIL " + b)
        return 1
    print("self-test: the reader still fails on an unreadable reason, an untyped .reason, a "
          "concatenated key, and a table entry with one language.")
    return 0


def main() -> int:
    if selftest() != 0:
        print("refusing to report a result: the reader is not proving what it claims.")
        return 1
    sources = [(str(p.relative_to(ROOT)), p.read_text(encoding="utf-8"), kinds)
               for p, kinds in SOURCES.items()]
    keys, table, failures = check(sources, TABLE.read_text(encoding="utf-8"))
    print(f"read {len(keys)} distinct refusal keys from {len(SOURCES)} Kotlin files; "
          f"the Dart table has {len(table)} entries, {len(DART_ONLY)} of them composed by the screen.")
    for line in failures:
        print("FAIL " + line)
    if failures:
        return 1
    print("every key the host can emit has Arabic and English wording.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
