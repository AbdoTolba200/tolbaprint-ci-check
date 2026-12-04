import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_hints.dart';

/// Spec 50.61: useful empty states that explain the next step and suggest
/// one action, instead of a blank screen.
void main() {
  test('row 61: every EmptyState in a screen carries a next-step message', () {
    final bad = <String>[];
    final pattern = RegExp(r'(?<![A-Za-z_])EmptyState\(');
    for (final f in Directory('lib/src/screens').listSync().whereType<File>()) {
      if (!f.path.endsWith('.dart')) continue;
      final s = f.readAsStringSync();
      for (final m in pattern.allMatches(s)) {
        var depth = 1, k = m.end;
        while (depth > 0 && k < s.length) {
          if (s[k] == '(') depth++;
          if (s[k] == ')') depth--;
          k++;
        }
        final body = s.substring(m.start, k);
        final line = '\n'.allMatches(s.substring(0, m.start)).length + 1;
        if (!body.contains('message:')) bad.add('${f.path}:$line');
      }
    }
    expect(bad, isEmpty, reason: 'EmptyState without a message: $bad');
  });

  test('row 61: an action label always comes with its handler (one action)', () {
    final bad = <String>[];
    final pattern = RegExp(r'(?<![A-Za-z_])EmptyState\(');
    for (final f in Directory('lib/src/screens').listSync().whereType<File>()) {
      if (!f.path.endsWith('.dart')) continue;
      final s = f.readAsStringSync();
      for (final m in pattern.allMatches(s)) {
        var depth = 1, k = m.end;
        while (depth > 0 && k < s.length) {
          if (s[k] == '(') depth++;
          if (s[k] == ')') depth--;
          k++;
        }
        final body = s.substring(m.start, k);
        final hasLabel = body.contains('actionLabel:');
        final hasHandler = body.contains('onAction:');
        if (hasLabel != hasHandler) bad.add(f.path);
      }
    }
    expect(bad, isEmpty);
  });

  test('row 61: every hint has Arabic and English text', () {
    for (final k in emptyHintKeys) {
      expect(emptyHintFor('ar', k).trim(), isNotEmpty);
      expect(emptyHintFor('en', k).trim(), isNotEmpty);
      expect(emptyHintFor('ar', k), isNot(emptyHintFor('en', k)));
    }
  });
}
