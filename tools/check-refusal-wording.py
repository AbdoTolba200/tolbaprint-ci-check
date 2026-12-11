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

What it also fails on (since the host refusal sweep). A message written at one of the reader positions
below may be a key, or nothing this script judges - but it may not be a sentence. That is the defect
the sweep removed: a refusal written as a sentence in the host can only ever speak the language it was
written in, and no screen can word it. The rule is deliberately narrow: it fails on Arabic text at a
reader position and says nothing about English text there, because the bridge's argument checks
(`error("printerId is required")`) are assertions about a caller's bug, not refusals a person reads.

The reader positions the sentence rule covers:
  * `error(...)` - the whole argument list, so a `?: "sentence"` fallback and a sentence nested in a
    template (`error("KEY: ${"..."}")`) are read, not only a bare literal;
  * `require(...) { "..." }` and `check(...) { "..." }`, as a bare literal;
  * a refusal carried in a state field, `someError = "..."`.

Scope, stated so a green here is not read as more than it is. This reads twelve files under
app/src/main: the validators, the preset store, the two print-flow classes, the document adapter, the
dispatcher, the page geometry, and the two activities. The rest of app/src/main is not read, and the
reason is not that it is clean: 110 files there carry Arabic, 1726 lines of it, and most of that is
legitimate UI copy in the Compose shell - permission rationales, screen labels, toasts. A rule that
failed on Arabic in those files would red on copy that is correct where it lives, and it could not
tell a refusal from a label. Bringing the rest in needs the shell question settled first.

What it does NOT prove:
  * Only the constructors and files listed in SOURCES are read. A refusal built elsewhere is not seen.
  * The sentence rule cannot see three shapes, and none of them is covered by a green run here: a
    sentence passed as a variable (`error(msg)`, the sentence built somewhere else), a toast() string,
    and any Compose label. At an `error(...)` position the whole argument list is read, so a
    `?: "sentence"` fallback and a sentence nested in a template are seen; at `require(...) { ... }`,
    `check(...) { ... }` and a state field the message is read as a bare literal, so a template there
    is not.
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
    # The document adapter, the dispatcher and the print flow controller are not here: they left the tree
    # with the framework print path, and a source this script reads must be a source that exists.
    MAIN / "printing/PageRotation.kt": ["requiremsg"],
    MAIN / "FlutterFrontendActivity.kt": ["errormsg"],
    MAIN / "MainActivity.kt": ["errormsg", "fieldmsg"],
    MAIN / "printing/ExtractFailureCodes.kt": ["constval"],
    # C2: the page-range refusal that reaches the submit door as a code, not a sentence.
    MAIN / "printing/PageRangeRefusal.kt": ["constval", "refused"],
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
    # 51.69: the host sends the wire code PRINT_SETTINGS_INCOMPATIBLE and print_refusal.dart maps it to this
    # key, so the key itself is never emitted by a host source. The sentence is the screen's, worded from the
    # refusal the response carries (reason plus params), which is the same case this set exists for.
    "PLAN_INCOMPATIBLE": "print_refusal.dart: maps the host's PRINT_SETTINGS_INCOMPATIBLE to this key and words it",
    # Row 50.97: these five ARE emitted by a host source, PrintDecisionEngine.kt, which this script does not
    # read - that file's 53 keys are worded by the decision panel's own text/textEn, and only these five are
    # worded from this table. Reading the file here would demand 48 new entries and turn a wording check into
    # a migration, so the five are named with the real difference rather than left stale.
    "PRINTER_REJECTED": "PrintDecisionEngine.kt emits it; the script does not read that file (48 of its keys are worded by the panel)",
    "STATE_BLOCKS_PRINTING": "PrintDecisionEngine.kt emits it; the script does not read that file (48 of its keys are worded by the panel)",
    "CAPABILITY_TRUST": "PrintDecisionEngine.kt emits it; the script does not read that file (48 of its keys are worded by the panel)",
    "SUPPLY_UNKNOWN": "PrintDecisionEngine.kt emits it; the script does not read that file (48 of its keys are worded by the panel)",
    "SUPPLY_LOW": "PrintDecisionEngine.kt emits it; the script does not read that file (48 of its keys are worded by the panel)",
}

KEY = r'"([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)*)"'
# The inside of any string literal, for the three message positions that may hold a key or a sentence.
ANY = r'((?:[^"\\]|\\.)*)'
# What a refusal key looks like when the quotes are off.
KEY_ONLY = re.compile(r'^[A-Z][A-Z0-9_]*(?:_[A-Z0-9]+)*$')
# A Kotlin string literal. A template is not one literal: `"KEY: ${"x"}"` is the literal `"KEY: ${"`,
# then the interpolated expression, then `"}"`. So Arabic can sit between two literals, where a scan
# that only looks inside literals cannot see it.
LITERAL_STRING = re.compile(r'"(?:[^"\\]|\\.)*"')
# Arabic script. A refusal written in it cannot be worded by a screen that is speaking English.
ARABIC = re.compile('[\u0600-\u06FF]')
# The readers whose positions the sentence rule applies to.
MESSAGE_KINDS = ("requiremsg", "errormsg", "fieldmsg")
SCANS = {
    "reasonvar": re.compile(r'\breason\s*=\s*([^\n,)]+)'),
    "listadd": re.compile(r'\badd\(\s*(' + KEY + r')\s*\)'),
    "constant": re.compile(r'\bCHANGED_REASON\s*=\s*([^\n]+)'),
    "vocabpair": re.compile(r'"([A-Z][A-Z0-9_]*)"\s+to\s+(?:listOf|emptyList)'),
    # 50.95: `require(...) { "KEY" }` - a precondition whose message is the refusal a caller sees.
    # 50.85: a precondition whose message is the refusal a caller sees. `check` is `require` that
    # throws IllegalStateException, so both read the same way. These three read any literal, not only a
    # key-shaped one, so the sentence rule below can fail on a refusal written as a sentence.
    "requiremsg": re.compile(r'(?:require|check)\([^\n]*\)\s*\{\s*"' + ANY + r'"'),
    # `error(...)` - a thrown message that may be a refusal key. The whole argument list is read, not
    # only a bare literal, so a sentence inside an expression at this position is still seen.
    "errormsg": re.compile(r'\berror\('),
    # A refusal carried in a state field, `error = "..."`.
    "fieldmsg": re.compile(r'\b\w*[Ee]rror\s*=\s*"' + ANY + r'"'),
    # 50.85's ninth site: a code declared as a constant, `const val X = "KEY"`. The extractor's failure
    # codes live this way, and the adapter now carries the code instead of its Arabic sentence.
    "constval": re.compile(r'\bconst val \w+ = "' + ANY + r'"'),
}


def call_args(text, open_idx):
    """Split the argument list whose '(' is at open_idx into top-level arguments.

    Strings, including raw strings and escapes, are skipped so a comma inside one cannot split an
    argument, and nested calls are counted so a params map's commas stay inside its own argument.
    """
    args, depth, start, i, n = [], 1, open_idx + 1, open_idx + 1, len(text)
    while i < n:
        c = text[i]
        # A comment inside an argument list is not part of the argument, and its own brackets and
        # commas are not the call's: an `error(...)` whose arguments carry a comment used to swallow
        # the next two thousand lines and read literals out of unrelated code.
        if text[i:i + 2] == '//':
            j = text.find('\n', i)
            i = n if j < 0 else j
            continue
        if text[i:i + 2] == '/*':
            j = text.find('*/', i + 2)
            i = n if j < 0 else j + 2
            continue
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


def forwarded_type(text, pos, receiver):
    """The type behind `x.reasonCode` / `x.reason`, or None when this script cannot tell.

    A refusal code is often carried out of a result object rather than written at the throw site, and
    the receiver is usually a local - `val extracted = extractSourceText()` - so the declared type is
    not on the val. It is on the function the val is assigned from, which is what this reads. The
    function may be declared below its use (a private helper at the foot of the class), so the whole
    file is searched and the nearest declaration wins.
    """
    t = declared_type(text, pos, receiver)
    if t is not None:
        return t
    for m in reversed(list(re.finditer(r'\bval\s+%s\s*=\s*([A-Za-z_][\w.]*)\s*\(' % re.escape(receiver), text[:pos]))):
        fn = m.group(1).split('.')[-1]
        decls = list(re.finditer(r'\bfun\s+(?:<[^>]*>\s*)?%s\s*\(' % re.escape(fn), text))
        if not decls:
            continue
        f = min(decls, key=lambda d: abs(d.start() - pos))
        depth, i = 1, f.end()
        while i < len(text) and depth:
            if text[i] == '(':
                depth += 1
            elif text[i] == ')':
                depth -= 1
            i += 1
        mm = re.match(r'\s*:\s*([\w.]+)', text[i:i + 120])
        if mm:
            return mm.group(1).split('.')[-1]
    return None


def read_error_message(text, pos, where, keys, problems):
    """Read one `error(...)` argument list: every literal in it, and any `x.reasonCode` forward.

    A literal here may be a key or English text (the bridge's own argument checks) - but not Arabic,
    which is the sentence rule. A `x.reasonCode` or `x.reason` forward is accepted only when the
    receiver's type is one of the extractor's result types, because that is the family of codes the
    table words; anything else is reported rather than trusted.
    """
    args = call_args(text, pos)
    for arg in args:
        for lit in LITERAL_STRING.finditer(arg):
            inner = lit.group(0)[1:-1]
            if KEY_ONLY.match(inner):
                keys.setdefault(inner, []).append(where)
            elif ARABIC.search(inner):
                problems.append(
                    f"{where}: a refusal written as an Arabic sentence where a key belongs: "
                    f"{inner[:60]!r}. A sentence here can only ever speak the language it was "
                    f"written in; the key is what lets a screen word it."
                )
        # A sentence can also sit in a template's expression, where no literal above can see it:
        # error("KEY: ${"..."}"). Blank the literals and read what is left.
        outside = LITERAL_STRING.sub('""', arg)
        hidden = ARABIC.search(outside)
        if hidden:
            run = outside[max(0, hidden.start() - 8):hidden.end() + 24].replace("\n", " ")
            problems.append(
                f"{where}: a refusal written as an Arabic sentence where a key belongs, nested in a "
                f"template: {run.strip()!r}. A sentence here can only ever speak the language it "
                f"was written in; the key is what lets a screen word it."
            )
        for fwd in re.finditer(r'\b([A-Za-z_]\w*)\.(reasonCode|reason)\b', arg):
            receiver, field = fwd.group(1), fwd.group(2)
            t = forwarded_type(text, pos, receiver)
            if t is None:
                problems.append(
                    f"{where}: {receiver}.{field} carries a refusal but this script cannot tell what "
                    f"type {receiver!r} is, so the code behind it cannot be traced."
                )
            elif not (t.endswith("TextResult") or t.endswith("DocxResult")):
                problems.append(
                    f"{where}: {receiver}.{field} reads off a {t}, which is not an extractor result, "
                    f"so it is not a refusal code this script can vouch for."
                )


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
                    if kind == "constval":
                        keys.setdefault(m.group(1), []).append(where)
                        continue
                    if kind == "errormsg":
                        read_error_message(text, m.end() - 1, where, keys, problems)
                        continue
                    if kind in MESSAGE_KINDS:
                        inner = m.group(1)
                        if KEY_ONLY.match(inner):
                            keys.setdefault(inner, []).append(where)
                        elif ARABIC.search(inner):
                            problems.append(
                                f"{where}: a refusal written as an Arabic sentence where a key belongs: "
                                f"{inner[:60]!r}. A sentence here can only ever speak the language it was "
                                f"written in; the key is what lets a screen word it."
                            )
                        # English text here is a programmer precondition, not a refusal a person reads.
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

fun e() {
    error("لا يمكن حفظ الإعداد باسم فارغ.")
    error("printerId is required")
    error("A_MESSAGE_KEY")
}

fun f() {
    val extracted = extractText()
    error(extracted.reasonCode.ifBlank { ExtractFailureCodes.NO_PRINTABLE_TEXT })
}

private fun extractText(): DocumentTextExtractor.TextResult = throw UnsupportedOperationException()

fun g(other: String) {
    error(other.reasonCode)
}

fun h() {
    error("NO_PRINTABLE_TEXT: ${"لا يوجد نص قابل للطباعة"}")
}

fun i() {
    error("NO_PRINTABLE_TEXT: ${ExtractFailureCodes.NO_PRINTABLE_TEXT}")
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
    # The sentence rule: Arabic at a message position fails, an English precondition does not, and a key
    # there is still read as a key.
    msg_keys, msg_problems = scan([(label, SELFTEST_KOTLIN, ["errormsg"])])
    if len(msg_problems) != 3:
        bad.append(f"expected the Arabic message, the String forward and the nested template, "
                   f"got {msg_problems}")
    else:
        if "Arabic sentence where a key belongs" not in msg_problems[0]:
            bad.append("the sentence failure did not say what was wrong")
        # A code carried out of an extractor result is a refusal the table words; a `.reasonCode` read
        # off anything else is not, and must still be reported.
        if not any("other.reasonCode" in p and "a String" in p for p in msg_problems):
            bad.append("did not report a .reasonCode read off a String")
        if any("extracted" in p for p in msg_problems):
            bad.append("reported a forward from a TextResult, which is where the codes come from: " +
                       " | ".join(p for p in msg_problems if "extracted" in p))
        # A sentence hidden in a template's expression is not inside any literal, and a template that
        # carries no Arabic must not be reported.
        if not any("nested in a template" in p for p in msg_problems):
            bad.append("did not report a sentence nested in a template's expression")
        if sum(1 for p in msg_problems if "nested in a template" in p) != 1:
            bad.append("reported a template that carries no Arabic, or reported one twice: " +
                       " | ".join(p for p in msg_problems if "template" in p))
    if "A_MESSAGE_KEY" not in msg_keys:
        bad.append("did not read a key written at a message position")
    if any("printerId" in p for p in msg_problems):
        bad.append("the sentence rule must not fail on an English programmer precondition")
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
          "concatenated key, a .reasonCode off a non-extractor type, a sentence nested in a "
          "template, and a table entry with one language; and it still accepts a code carried out "
          "of an extractor result.")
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
