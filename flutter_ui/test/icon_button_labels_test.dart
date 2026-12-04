import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/a11y_labels.dart';

/// Row 76: an icon-only button with no name is silent to TalkBack. Every
/// IconButton in lib carries a tooltip (which is also its spoken label).
void main() {
  test('row 76: every IconButton has a tooltip', () {
    final bad = <String>[];
    final re = RegExp(r'IconButton(?:\.(?!styleFrom)\w+)?\(');
    for (final e in Directory('lib').listSync(recursive: true)) {
      if (e is! File || !e.path.endsWith('.dart')) continue;
      final s = e.readAsStringSync();
      for (final m in re.allMatches(s)) {
        var i = m.end, d = 1;
        while (i < s.length && d > 0) {
          if (s[i] == '(') d++;
          if (s[i] == ')') d--;
          i++;
        }
        if (!s.substring(m.start, i).contains('tooltip:')) {
          bad.add('${e.path}:${'\n'.allMatches(s.substring(0, m.start)).length + 1}');
        }
      }
    }
    expect(bad, isEmpty, reason: '$bad');
  });

  test('row 76: every label has an Arabic and an English word, none empty', () {
    for (final k in a11yLabelKeys) {
      expect(a11yLabelFor('ar', k).trim(), isNotEmpty);
      expect(a11yLabelFor('en', k).trim(), isNotEmpty);
      expect(a11yLabelFor('ar', k), isNot(a11yLabelFor('en', k)));
    }
  });

  testWidgets('row 76: the label is spoken for the icon button', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
            body: Builder(
                builder: (c) => IconButton(
                    tooltip: a11yLabel(c, 'clear'),
                    onPressed: () {},
                    icon: const Icon(Icons.close))))));
    expect(find.byTooltip('مسح'), findsOneWidget);
    h.dispose();
  });
}
