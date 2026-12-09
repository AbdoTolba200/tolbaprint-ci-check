#!/usr/bin/env python3
"""The layer boundary, checked instead of described.

The owner's rule (13:07, 9 Dec 2026): each language does one job, and the separation is real.
  Rust (native/printer_core): every network, protocol and discovery decision, and every print
      decision - whether to print, over which protocol, with which settings. No Android code.
  Kotlin: the bridge only - JNI, USB, PrintService, permissions, Room, the local web service. No
      socket, no protocol, no protocol bytes.
  Dart/Flutter: presentation only - it reads state from the bridge and issues commands. No
      protocol, no print decision.

The charter is docs/LAYERS.md in the private repository; this script is what makes it true. It
reads the production sources and refuses the three things a Kotlin network or protocol
implementation cannot exist without (a socket, an HTTP request of its own, NsdManager) and the
protocol byte streams that belong to the engine, and it refuses Dart files that carry protocol
vocabulary or decide a protocol.

It is a source scan rather than a behavioural test on purpose, and it follows
SsdpOwnershipTest, which is the same idea for one protocol: the behaviour is asserted in Rust
(native/printer_core/tests/*), and a behavioural Kotlin test would only prove the bridge still
parses JSON.

THE ALLOWLIST IS DEBT, NOT A LOOPHOLE. tools/layer-allow.txt lists the files that still hold
work the migration has not moved yet, each with the item that removes it, plus the few entries
that are justified permanently (marked `exception`, with the reason). Two rules keep it honest:

  * an entry that matches nothing FAILS the check, so an allowlist entry cannot outlive its
    reason. The list shrinks by itself as sites move;
  * an entry names one file and the rules it is allowed to break. There is no prefix or glob
    form, so a new file can never be covered by an old entry by accident.

Usage:
  tools/check-layers.py                # check the tree, exit 1 on a violation
  tools/check-layers.py --list         # print the allowlist with what each entry still matches
  tools/check-layers.py --selftest     # prove every rule still fires, and that comments do not
"""
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ALLOWLIST = os.path.join(REPO, 'tools', 'layer-allow.txt')

# Each rule is a claim about a file that cannot do that thing and still be a bridge.
# `where` is the layer the rule polices.
# A rule's last field, when present, says how its text is prepared before matching:
#   'code-only'  string literals are removed first, so a port number inside a user-facing sentence
#                ("e.g. 631, 9100 or 515") is presentation and not a decision, while the same
#                number in a `when (port)` is a decision.
RULES = [
    # --- Kotlin: the socket and the request are the engine's ---
    ('kotlin-socket', 'kotlin',
     re.compile(r'\b(DatagramSocket|MulticastSocket|ServerSocket|SocketChannel|'
                r'java\.net\.Socket|InetSocketAddress|InetAddress)\b'),
     'opens a socket of its own instead of asking the engine'),
    ('kotlin-http', 'kotlin',
     re.compile(r'(HttpURLConnection|openConnection\(|OkHttpClient|HttpClient\()'),
     'makes an HTTP request of its own instead of asking the engine'),
    ('kotlin-nsd', 'kotlin',
     re.compile(r'\bNsdManager\b'),
     'drives the platform mDNS resolver instead of the engine'),
    ('kotlin-protocol-bytes', 'kotlin',
     re.compile(r'(@PJL|ESC&l|\\u001B&l|\^XA\b|\^PQ\b|<scan:ScanSettings|ScanJobs|application/ipp|'
                r'M-SEARCH|ssdp:discover)'),
     'builds or parses protocol bytes in Kotlin'),
    # --- Dart: presentation reads state, it does not decide it ---
    ('dart-protocol-bytes', 'dart',
     re.compile(r"(@PJL|\\u001B&l|\^XA\b|ScanJobs|application/ipp|M-SEARCH|ssdp:discover)"),
     'carries protocol bytes or a protocol request in Dart'),
    ('dart-port-decision', 'dart',
     re.compile(r'\b(631|9100|9101|9102|9103|9104|9105|9106|9107|515|1515|2515|20515|8631|10631|18631)\b'),
     'decides a protocol or a port in Dart instead of reading the engine\'s answer', 'code-only'),
]

ALLOWLIST_REASON_HEADER = '''# What the layer boundary allows today, and why. Read by tools/check-layers.py.
#
# Format: path | rules | kind | reason
#   path    one file, relative to the repository root. No prefixes, no globs: a new file is never
#           covered by an old entry.
#   rules   comma-separated rule ids, or * for every rule that fires on that file.
#   kind    debt        work the migration has not moved yet; the reason names the item that does
#           exception   justified permanently; the reason says why the split allows it
#   reason  one line. For debt, name the item. For an exception, name the reason.
#
# An entry that matches nothing fails the check: the list cannot outlive its reasons.
'''


def strip_comments(text, language):
    """Drop comments, keep string literals.

    A token quoted in a comment is a token nobody executes - the bridge's own doc comments name
    them - so comments must not trip the check. String literals are kept, because a protocol
    token in a string is exactly what this looks for, and the `//` inside "http://..." must not
    be mistaken for a comment.
    """
    out = []
    i = 0
    n = len(text)
    quote = None
    while i < n:
        ch = text[i]
        if quote is not None:
            out.append(ch)
            if ch == '\\' and i + 1 < n:
                out.append(text[i + 1])
                i += 2
                continue
            if ch == quote:
                quote = None
            i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(ch)
            i += 1
            continue
        if ch == '/' and i + 1 < n and text[i + 1] == '/':
            while i < n and text[i] != '\n':
                i += 1
            continue
        if ch == '/' and i + 1 < n and text[i + 1] == '*':
            i += 2
            while i + 1 < n and not (text[i] == '*' and text[i + 1] == '/'):
                i += 1
            i += 2
            continue
        out.append(ch)
        i += 1
    return ''.join(out)


def source_files(root, suffix, subdir):
    directory = os.path.join(root, subdir)
    if not os.path.isdir(directory):
        return []
    found = []
    for base, _dirs, names in os.walk(directory):
        for name in sorted(names):
            if name.endswith(suffix):
                found.append(os.path.join(base, name))
    return sorted(found)


def load_allowlist(path):
    entries = []
    if not os.path.isfile(path):
        raise SystemExit('REFUSED: %s is missing, so nothing is allowed and the check cannot run' % path)
    with open(path, encoding='utf-8') as handle:
        for number, line in enumerate(handle, 1):
            line = line.strip()
            if not line or line.startswith('#'):
                continue
            parts = [part.strip() for part in line.split('|')]
            if len(parts) != 4:
                raise SystemExit('%s:%d: expected "path | rules | kind | reason"' % (path, number))
            entry_path, rules, kind, reason = parts
            if kind not in ('debt', 'exception'):
                raise SystemExit('%s:%d: kind must be debt or exception, not %r' % (path, number, kind))
            if not reason:
                raise SystemExit('%s:%d: an entry without a reason is a loophole' % (path, number))
            entries.append({
                'path': entry_path,
                'rules': [rule.strip() for rule in rules.split(',') if rule.strip()],
                'kind': kind,
                'reason': reason,
                'line': number,
            })
    return entries


def strip_strings(text):
    """Remove string literals, keeping the code around them."""
    out = []
    i = 0
    n = len(text)
    quote = None
    while i < n:
        ch = text[i]
        if quote is not None:
            if ch == '\\' and i + 1 < n:
                i += 2
                continue
            if ch == quote:
                quote = None
            i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(' ')
            i += 1
            continue
        out.append(ch)
        i += 1
    return ''.join(out)


def violations_in(text, where):
    """The rule ids that fire on this text."""
    stripped = strip_comments(text, where)
    code_only = None
    hits = []
    for rule in RULES:
        rule_id, layer, pattern = rule[0], rule[1], rule[2]
        mode = rule[4] if len(rule) > 4 else 'all'
        if layer != where:
            continue
        haystack = stripped
        if mode == 'code-only':
            if code_only is None:
                code_only = strip_strings(stripped)
            haystack = code_only
        if pattern.search(haystack):
            hits.append(rule_id)
    return hits


def scan(root):
    """Every production file with the rules it breaks."""
    results = []
    for path in source_files(root, '.kt', os.path.join('app', 'src', 'main', 'java')):
        results.append((os.path.relpath(path, root).replace(os.sep, '/'), 'kotlin', path))
    for path in source_files(root, '.dart', os.path.join('flutter_ui', 'lib')):
        results.append((os.path.relpath(path, root).replace(os.sep, '/'), 'dart', path))
    found = []
    for relative, where, absolute in results:
        with open(absolute, encoding='utf-8', errors='replace') as handle:
            hits = violations_in(handle.read(), where)
        if hits:
            found.append((relative, hits))
    return found, len(results)


def check(root, allowlist_path):
    entries = load_allowlist(allowlist_path)
    by_path = {}
    for entry in entries:
        if entry['path'] in by_path:
            raise SystemExit('%s lists %s twice' % (allowlist_path, entry['path']))
        by_path[entry['path']] = entry
    found, scanned = scan(root)
    problems = []
    used = set()
    for relative, hits in found:
        entry = by_path.get(relative)
        if entry is None:
            problems.append('%s: %s' % (relative, ', '.join(hits)))
            continue
        used.add(relative)
        allowed = entry['rules']
        if '*' in allowed:
            continue
        unexpected = [hit for hit in hits if hit not in allowed]
        if unexpected:
            problems.append('%s: %s (the entry allows %s)' % (
                relative, ', '.join(unexpected), ', '.join(allowed)))
    for entry in entries:
        if entry['path'] not in used:
            problems.append('%s: the allowlist entry (line %d) matches nothing any more - delete it (%s)' % (
                entry['path'], entry['line'], entry['reason']))
    return problems, found, entries, scanned


def describe(found, entries):
    lines = []
    by_path = {entry['path']: entry for entry in entries}
    for relative, hits in found:
        entry = by_path.get(relative)
        if entry is None:
            lines.append('  %-70s %s' % (relative, ', '.join(hits)))
        else:
            lines.append('  %-70s %s   [%s: %s]' % (
                relative, ', '.join(hits), entry['kind'], entry['reason']))
    return '\n'.join(lines)


def selftest():
    """Every rule must still fire on a line that breaks it, and comments must not fire."""
    samples = {
        'kotlin-socket': 'val s = DatagramSocket()',
        'kotlin-http': 'val c = URL(u).openConnection() as HttpURLConnection',
        'kotlin-nsd': 'val nsd = getSystemService(NsdManager::class.java)',
        'kotlin-protocol-bytes': 'val p = "@PJL SET COPIES=1\\r\\n"',
    }
    failures = []
    for rule_id, sample in samples.items():
        if rule_id not in violations_in(sample, 'kotlin'):
            failures.append('the %s rule no longer fires on %r' % (rule_id, sample))
    dart_samples = {
        'dart-protocol-bytes': "final body = '@PJL SET PAPER=A4';",
        'dart-port-decision': "if (const [9100, 9101].contains(port)) return 'RAW';",
    }
    for rule_id, sample in dart_samples.items():
        if rule_id not in violations_in(sample, 'dart'):
            failures.append('the %s rule no longer fires on %r' % (rule_id, sample))
    # A comment naming a token is not a violation: the bridge's doc comments quote them.
    if violations_in('// a DatagramSocket would be wrong here\nval x = 1', 'kotlin'):
        failures.append('a comment naming a socket trips the check')
    if violations_in('/* @PJL lives in the engine */\nval x = 1', 'kotlin'):
        failures.append('a block comment naming a token trips the check')
    # A URL in a string is not a comment: the token after "//" must still be seen.
    if 'kotlin-http' not in violations_in('val u = "http://h/x" + openConnection()', 'kotlin'):
        failures.append('a "//" inside a string swallowed the rest of the line')
    # The rules must not fire on the layers they do not police.
    if violations_in('val s = DatagramSocket()', 'dart'):
        failures.append('a Kotlin rule fires on Dart')
    if failures:
        for failure in failures:
            sys.stderr.write('SELFTEST FAILED: %s\n' % failure)
        return 1
    print('selftest: every rule fires, comments do not, and the layers stay separate')
    return 0


def main(argv):
    if '--selftest' in argv:
        return selftest()
    root = REPO
    problems, found, entries, scanned = check(root, ALLOWLIST)
    if '--list' in argv:
        print('allowlist (%d entries):' % len(entries))
        print(describe(found, entries))
        return 0 if not problems else 1
    if problems:
        sys.stderr.write('LAYER BOUNDARY VIOLATED (%d):\n' % len(problems))
        for problem in problems:
            sys.stderr.write('  %s\n' % problem)
        sys.stderr.write(
            '\nThe charter is docs/LAYERS.md. A file that breaks a rule must move its work into the\n'
            'engine, or be added to tools/layer-allow.txt as debt with the item that removes it.\n')
        return 1
    print('layer boundary: %d production files scanned, %d of them allowed as debt or exception, '
          '0 violations' % (scanned, len(entries)))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
