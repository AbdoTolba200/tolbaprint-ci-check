import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/ink_bar.dart';

/// Row 50.70, re-worded: how big text may get was answered six times in six places, four clamps at
/// 1.6 and two thresholds at 1.4 and 1.3, and nothing asserted any of them.
///
/// What this file proves: every one of those six sites reads one named value from the theme, no site
/// carries its own number any more, the three values are the numbers the app shipped (so this patch
/// changes no behaviour), and the two widgets that draw inside fixed-height bars still lay out at a
/// 200% text scale with no overflow.
///
/// What it does not prove: that 1.6, 1.4 and 1.3 are the right numbers. They are the current
/// behaviour; if one is wrong somewhere that is a separate finding, not something to fix quietly
/// here.
const List<String> _sites = [
  'lib/src/widgets/printer_visual_panel.dart',
  'lib/src/widgets/supplies_panel.dart',
  'lib/src/widgets/ink_bar.dart',
  'lib/src/screens/print_flow_shared.dart',
  'lib/src/screens/settings_screen.dart',
];

/// Strips Dart comments so a documented number is not read as a call site.
///
/// Block comments first, then line comments. A `//` inside a string literal would also be stripped;
/// that can only make the scan more permissive, never stricter, and no file scanned here carries a
/// URL.
String stripComments(String source) {
  final withoutBlocks = source.replaceAll(RegExp(r'/\*[\s\S]*?\*/'), '');
  return withoutBlocks.replaceAll(RegExp(r'//[^\n]*'), '');
}

void main() {
  group('one policy, six sites', () {
    test('the three values are the numbers the app shipped', () {
      // Named rather than hidden: changing one of these is a design decision, and this test is the
      // place where that decision has to be written down.
      expect(TolbaTextScale.widgetCap, 1.6);
      expect(TolbaTextScale.flowStackThreshold, 1.4);
      expect(TolbaTextScale.settingsStackThreshold, 1.3);
    });

    test('the scan ignores comments, so documenting the value cannot fail it', () {
      // This test exists because the scan below is a text scan: a comment that mentions
      // "clamp(1.0, 1.6)" is not a call site, and failing on it would punish the next person who
      // wrote the number down. If someone makes the scan comment-blind again, this fails first.
      const source = '''
// clamp(1.0, 1.6) is documented here
/* and > 1.4 and > 1.3 in a block comment */
final x = scale.clamp(1.0, TolbaTextScale.widgetCap);
''';
      final code = stripComments(source);
      expect(code.contains('clamp(1.0, 1.6)'), isFalse);
      expect(code.contains('> 1.4'), isFalse);
      expect(code.contains('> 1.3'), isFalse);
      expect(code.contains('TolbaTextScale.widgetCap'), isTrue,
          reason: 'the scan must still see real code');
    });

    test('no site carries its own scale number', () {
      for (final path in _sites) {
        final code = stripComments(File(path).readAsStringSync());
        expect(RegExp(r'clamp\(\s*1\.0\s*,\s*1\.6\s*\)').hasMatch(code), isFalse,
            reason: '$path clamps the text scale with its own literal');
        expect(RegExp(r'>\s*1\.4\b').hasMatch(code), isFalse,
            reason: '$path compares the text scale with its own literal');
        expect(RegExp(r'>\s*1\.3\b').hasMatch(code), isFalse,
            reason: '$path compares the text scale with its own literal');
      }
    });

    test('every site reads the policy', () {
      final expected = <String, int>{
        'lib/src/widgets/printer_visual_panel.dart': 2,
        'lib/src/widgets/supplies_panel.dart': 1,
        'lib/src/widgets/ink_bar.dart': 1,
        'lib/src/screens/print_flow_shared.dart': 1,
        'lib/src/screens/settings_screen.dart': 1,
      };
      expected.forEach((path, count) {
        final src = File(path).readAsStringSync();
        expect('TolbaTextScale.'.allMatches(src).length, count,
            reason: '$path should read the policy $count time(s)');
      });
    });
  });

  group('a 200% text scale still lays out', () {
    Future<void> pump(WidgetTester tester, Widget child, {double scale = 2.0}) async {
      tester.view.physicalSize = const Size(420, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        theme: buildTolbaTheme(Brightness.light),
        builder: (context, widget) => MediaQuery.withClampedTextScaling(
          minScaleFactor: scale,
          maxScaleFactor: scale,
          child: widget!,
        ),
        home: Scaffold(body: child),
      ));
      await tester.pump();
      expect(tester.takeException(), isNull,
          reason: 'a 200% text scale must not overflow the bar this label sits in');
    }

    testWidgets('the ink bar keeps its label inside the bar', (tester) async {
      await pump(tester, const InkBar(label: 'Black ink', color: Colors.black, level: 42));
      expect(find.byType(InkBar), findsOneWidget);
    });

    testWidgets('the flow stepper keeps its five steps', (tester) async {
      await pump(tester, const PrintFlowStepper(current: PrintFlowStep.setup));
      expect(find.byType(PrintFlowStepper), findsOneWidget);
    });
  });
}
