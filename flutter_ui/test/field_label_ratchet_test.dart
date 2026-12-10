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
}
