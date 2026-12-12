import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';

/// The capabilities list says what each attribute is in the reader's language, and leaves the printer's claims alone.
///
/// The host composes the attribute labels in Arabic (CapabilityConfidence.kt:258-264) and the screen drew them as sent,
/// so an English screen carried Arabic headings over English values - the same defect as everything else this week,
/// pointing the other way. The attribute's own key is stable, so the heading is chosen from it; what the attribute
/// SAYS is the printer's claim and is shown exactly as sent.
///
/// What this covers: the headings in both languages on the real screen, an attribute key this build has no word for,
/// and a state token that is not one of the known ones.
/// What it does not cover: the values themselves, which are evidence and are not touched, and the confidence summary.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Map<String, dynamic> payload() => <String, dynamic>{
        'attributes': <dynamic>[
          <String, dynamic>{
            'key': 'supportedPaperSizes',
            'label': 'أحجام الورق',
            'value': 'A4, A5',
            'state': 'SUPPORTED',
            'source': 'ipp',
            'lastVerifiedAt': 0,
            'confidence': 'AVAILABLE',
          },
          <String, dynamic>{
            'key': 'someFutureAttribute',
            'label': 'سمة لم يعرفها هذا البناء',
            'value': 'x',
            'state': 'partial_something',
            'source': 'ipp',
            'lastVerifiedAt': 0,
            'confidence': 'AVAILABLE',
          },
        ],
      };

  Future<void> pumpScreen(WidgetTester tester, String locale) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: CapabilitiesPanel(
          capabilities: payload(),
          legacyRows: const <DiagnosticVm>[],
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  test('the words: a known key is worded, an unknown key keeps the host label', () {
    expect(capabilityWord('en', 'supportedPaperSizes', 'أحجام الورق'), 'Paper sizes');
    expect(capabilityWord('ar', 'supportedPaperSizes', 'أحجام الورق'), 'أحجام الورق');
    expect(capabilityWord('en', 'someFutureAttribute', 'host label'), 'host label');
    expect(capabilityWord('en', '', 'host label'), 'host label');
  });

  testWidgets('the English screen heads the attribute in English and keeps the value as sent', (tester) async {
    await pumpScreen(tester, 'en');
    expect(find.text('Paper sizes'), findsOneWidget);
    expect(find.text('أحجام الورق'), findsNothing,
        reason: 'an Arabic heading under an English screen is the defect this removes');
    expect(find.text('A4, A5'), findsOneWidget, reason: 'the value is the printer\'s claim and is not reworded');
    // A key this build has no word for keeps the host's label rather than inventing one.
    expect(find.text('سمة لم يعرفها هذا البناء'), findsOneWidget);
  });

  testWidgets('the Arabic screen heads it in Arabic, and an unknown state is shown as sent, not shouted',
      (tester) async {
    await pumpScreen(tester, 'ar');
    expect(find.text('أحجام الورق'), findsWidgets);
    expect(find.text('Paper sizes'), findsNothing);
    // The unknown state token is the core's word for it: shown exactly as sent, never upper-cased into a label.
    expect(find.text('partial_something'), findsOneWidget);
    expect(find.text('PARTIAL_SOMETHING'), findsNothing,
        reason: 'upper-casing a machine token only makes it look like a label');
  });
}
