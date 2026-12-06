import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/a11y_settings_section.dart';

/// Rows 42 and 75: the suggestions switch is on the settings screen, its choice
/// is saved through the host and rolls back when the save fails, the queue panel
/// reads the same setting, and the contrast check reports the pairs the app
/// draws text on. The source guards fail if a caller is removed.
Widget _host(Future<void> Function(bool) save, {bool enabled = true}) => MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: AccessibilitySection(
            lang: 'en',
            suggestionsEnabled: enabled,
            onSuggestionsChanged: save,
          ),
        ),
      ),
    );

void main() {
  group('contrast check', () {
    test('a scheme that meets AA reports no failures', () {
      final scheme = ColorScheme.fromSeed(seedColor: Colors.indigo);
      expect(contrastFailures(scheme), isEmpty);
    });

    test('a pair below AA is named, not silently accepted', () {
      final scheme = ColorScheme.fromSeed(seedColor: Colors.indigo)
          .copyWith(primary: const Color(0xFFFFF176), onPrimary: Colors.white);
      expect(contrastFailures(scheme), contains('onPrimary/primary'));
    });
  });

  group('the suggestions switch', () {
    testWidgets('turning it off saves false through the host', (tester) async {
      final saved = <bool>[];
      await tester.pumpWidget(_host((v) async {
        saved.add(v);
      }));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('settings.suggestions')), findsOneWidget);
      await tester.tap(find.byKey(const Key('settings.suggestions')));
      await tester.pumpAndSettle();
      expect(saved, [false]);
      expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsNothing);
    });

    testWidgets('a failed save puts the switch back and says so', (tester) async {
      await tester.pumpWidget(_host((v) async => throw StateError('host refused')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('settings.suggestions')));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsOneWidget);
      final tile = tester.widget<SwitchListTile>(
        find.byKey(const Key('settings.suggestions')),
      );
      expect(tile.value, isTrue);
    });
  });

  test('the settings screen is the caller of the accessibility section', () {
    final src = File('lib/src/screens/settings_screen.dart').readAsStringSync();
    expect(src.contains("import '../widgets/a11y_settings_section.dart';"), isTrue);
    expect(src.contains('AccessibilitySection('), isTrue);
    expect(src.contains("'suggestionsEnabled': v"), isTrue);
    expect(src.contains('_buildA11ySection('), isTrue);
  });

  test('the queue panel reads the same setting before suggesting anything', () {
    final src = File('lib/src/widgets/queue_and_security.dart').readAsStringSync();
    expect(src.contains('widget.bridge.settings.suggestionsEnabled'), isTrue);
  });
}
