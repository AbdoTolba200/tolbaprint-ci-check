// Ratchet: every field label in the app goes through fieldLabel, so no field can quietly bring the
// cut back.
//
// Flutter's InputDecorator pins a label's line height to 1.0 after merging any labelStyle, and at
// 1.0 Cairo's Arabic ink is cut at the field border. field_label.dart is the one place that hands
// the decorator a label with its own line box. This test reads the source rather than a list, so
// the thirty-fifth field and the thirty-sixth are covered without anyone updating a count here.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('no field label bypasses fieldLabel', () {
    final root = Directory('lib/src');
    expect(root.existsSync(), isTrue, reason: 'lib/src not found from ${Directory.current.path}');
    const helper = 'lib/src/widgets/field_label.dart';
    final offenders = <String>[];
    var callSites = 0;
    for (final entity in root.listSync(recursive: true)) {
      if (entity is! File || !entity.path.endsWith('.dart')) continue;
      final path = entity.path.replaceAll('\\', '/');
      final text = entity.readAsStringSync();
      if (path != helper && text.contains('labelText:')) {
        offenders.add(path);
      }
      if (path != helper) {
        callSites += RegExp(r'fieldLabel\(').allMatches(text).length;
      }
    }
    expect(offenders, isEmpty,
        reason: 'these files still pass labelText to a decoration, which pins the line box to 1.0 '
            'and cuts Cairo\'s Arabic ink: $offenders');
    // A migration that emptied itself would pass the check above; this says it did not.
    expect(callSites, greaterThan(20),
        reason: 'only $callSites fieldLabel call sites were found, so the migration is missing');
  });

  // The other half of the same ratchet. Since the label is a widget (fieldLabel), a test that
  // finds an app field by `decoration.labelText` matches nothing: it either fails for a reason
  // that has nothing to do with what it asserts, or it passes while looking at the wrong thing.
  // This rule reads test/ for that stale read. It deliberately does not refuse `labelText:` in a
  // hand-built fixture: a fixture is not an app field, and the ratchet guards the app's fields.
  test('no test finds an app field by its old labelText', () {
    final root = Directory('test');
    expect(root.existsSync(), isTrue, reason: 'test not found from ${Directory.current.path}');
    const self = 'test/field_label_ratchet_test.dart';
    final offenders = <String>[];
    var scanned = 0;
    for (final entity in root.listSync(recursive: true)) {
      if (entity is! File || !entity.path.endsWith('.dart')) continue;
      final path = entity.path.replaceAll('\\', '/');
      if (path == self) continue;
      scanned++;
      final lines = entity.readAsStringSync().split('\n');
      for (var i = 0; i < lines.length; i++) {
        if (lines[i].contains('.labelText')) offenders.add('$path:${i + 1}');
      }
    }
    expect(scanned, greaterThan(300),
        reason: 'only $scanned test files were scanned, so the rule is not reaching the suite');
    expect(offenders, isEmpty,
        reason: 'these tests find an app field by the labelText the app no longer sets, so they '
            'are looking in a place the label has left: $offenders');
  });
}
