// The reachability ratchet: copy that nothing reads, and screens nothing routes to.
//
// Measured on 2026-12-10: 716 ARB keys of which 132 appeared nowhere outside lib/l10n, and three public screens
// nothing referenced. This test does not demand zero - a check that starts red on 132 known items teaches everyone
// to ignore it. It fails on any NEW dead key or NEW unrouted screen, and it fails when a baseline entry becomes
// reachable again, so the baseline can only shrink.
//
// A key counts as used when its name appears as an identifier anywhere in lib outside lib/l10n: that covers
// `l10n.key`, `AppLocalizations.of(context).key`, a switch or a table of names, and string interpolation. Counting
// only `l10n.` would inflate the baseline with keys the tree really does read.
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _libDir = 'lib';
const _l10nDir = 'lib/l10n';
const _baselinePath = 'test/ui_reachability_baseline.json';

List<File> _dartFiles(String dir) => Directory(dir)
    .listSync(recursive: true)
    .whereType<File>()
    .where((f) => f.path.endsWith('.dart'))
    .toList();

List<String> _arbKeys() {
  final raw = File('lib/l10n/app_ar.arb').readAsStringSync();
  final map = jsonDecode(raw) as Map<String, dynamic>;
  return map.keys.where((k) => !k.startsWith('@')).toList()..sort();
}

/// Every line of lib outside the generated localisation directory, joined: one haystack for the identifier search.
String _libHaystack() => _dartFiles(_libDir)
    .where((f) => !f.path.startsWith(_l10nDir))
    .map((f) => f.readAsStringSync())
    .join('\n');

List<String> _deadKeys(String haystack) {
  final dead = <String>[];
  for (final key in _arbKeys()) {
    final hit = RegExp('\\b${RegExp.escape(key)}\\b').hasMatch(haystack);
    if (!hit) dead.add(key);
  }
  return dead;
}

/// Screen files no route reaches. Import reachability from the entry point, not a name search: a file can be
/// imported by a screen that itself is never routed, and a screen that app.dart stopped routing to is work that
/// exists and nobody can open - the held-jobs defect and the identity defect in the same shape.
List<String> _unroutedScreens() {
  final files = _dartFiles(_libDir);
  final texts = {for (final f in files) f.path: f.readAsStringSync()};
  final importRe = RegExp(r"import\s+'([^']+\.dart)'");
  final reached = <String>{'lib/main.dart'};
  final queue = <String>['lib/main.dart'];
  while (queue.isNotEmpty) {
    final current = queue.removeLast();
    final dir = current.substring(0, current.lastIndexOf('/'));
    for (final m in importRe.allMatches(texts[current] ?? '')) {
      final raw = m.group(1)!;
      if (raw.startsWith('package:') || raw.startsWith('dart:')) continue;
      final parts = <String>[];
      for (final seg in '$dir/$raw'.split('/')) {
        if (seg == '.') continue;
        if (seg == '..') {
          if (parts.isNotEmpty) parts.removeLast();
        } else {
          parts.add(seg);
        }
      }
      final path = parts.join('/');
      if (texts.containsKey(path) && reached.add(path)) queue.add(path);
    }
  }
  return files
      .map((f) => f.path)
      .where((p) => p.startsWith('$_libDir/src/screens/') && !reached.contains(p))
      .map((p) => p.split('/').last.replaceAll('.dart', ''))
      .toList()
    ..sort();
}

void main() {
  test('no new dead ARB key, and the baseline only shrinks', () {
    final baseline = jsonDecode(File(_baselinePath).readAsStringSync()) as Map<String, dynamic>;
    final known = (baseline['deadKeys'] as List).cast<String>().toSet();
    final dead = _deadKeys(_libHaystack()).toSet();

    final added = dead.difference(known).toList()..sort();
    final fixed = known.difference(dead).toList()..sort();

    expect(added, isEmpty,
        reason: 'New copy nothing reads: ${added.join(', ')}. Either wire it or do not add it.');
    expect(fixed, isEmpty,
        reason: 'These are reachable now: ${fixed.join(', ')}. Remove them from $_baselinePath - the baseline '
            'may only shrink, and leaving them in hides the next real dead key.');
  });

  test('no screen dropped out of reach, and the baseline only shrinks', () {
    final baseline = jsonDecode(File(_baselinePath).readAsStringSync()) as Map<String, dynamic>;
    final known = (baseline['unroutedScreens'] as List).cast<String>().toSet();
    final unrouted = _unroutedScreens().toSet();

    final added = unrouted.difference(known).toList()..sort();
    final fixed = known.difference(unrouted).toList()..sort();

    expect(added, isEmpty,
        reason: 'These screens are named in no other file: ${added.join(', ')}. A screen nothing routes to is '
            'work that exists and nobody can reach.');
    expect(fixed, isEmpty,
        reason: 'These are routed now: ${fixed.join(', ')}. Remove them from $_baselinePath.');
  });
}
