import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';

/// Spec 50.72: the confidence figure and the group counts on the capabilities
/// panel follow the saved numeral style. Attribute values the engine sent
/// (names, ISO times) are left as the engine wrote them.
void main() {
  Widget host(NumeralStyle style) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: CapabilitiesPanel(
            numerals: style,
            legacyRows: const [],
            capabilities: {
              'confidenceSummary': {'score': 0.82, 'label': 'high'},
              'attributes': [
                {'id': 'duplex', 'name': 'Duplex', 'value': 'long-edge', 'state': 'supported'},
                {'id': 'color', 'name': 'Color', 'value': 'yes', 'state': 'supported'},
                {'id': 'stapler', 'name': 'Stapler', 'value': '', 'state': 'unsupported'},
              ],
            },
          ),
        ),
      );

  void tall(WidgetTester t) {
    t.view.physicalSize = const Size(800, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  testWidgets('western digits keep the figure and the counts as sent', (t) async {
    tall(t);
    await t.pumpWidget(host(NumeralStyle.western));
    expect(find.text('82%'), findsOneWidget);
    expect(find.textContaining(isolateBidiRuns('(2)')), findsOneWidget);
    expect(find.textContaining(isolateBidiRuns('(1)')), findsOneWidget);
  });

  testWidgets('hindi digits convert the figure and the counts, not the engine text', (t) async {
    tall(t);
    await t.pumpWidget(host(NumeralStyle.hindi));
    expect(find.text('٨٢%'), findsOneWidget);
    expect(find.textContaining('(٢)'), findsOneWidget);
    expect(find.textContaining('(١)'), findsOneWidget);
    expect(find.text('82%'), findsNothing);
    expect(find.textContaining('long-edge'), findsOneWidget);
  });
}
