import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// Row 50.96: a printer the engine ruled out is shown in the language on screen.
///
/// What these tests prove: the decision engine's scaling blocker reaches the panel as a key and its
/// value, the panel words it from the app's own table, the Arabic is the sentence the engine itself
/// writes today word for word, the English is the English, and neither screen shows the other
/// language. A key this build has no words for is shown as the host wrote it, and a host that still
/// sends a bare sentence is shown as it always was.
///
/// What they do not prove: that the Kotlin half compiles, or that the host sends the new shape - that
/// is CI, on the host side. The Arabic wording is marked for native review in the table.
void main() {
  /// The engine's own sentence for this blocker, verbatim from PrintDecisionEngine.kt:
  /// "التحجيم المطلوب ($wanted) غير مدعوم في هذه الطابعة." with the mode filled in. It is the string
  /// the Arabic screen shows today, so it is the string the Arabic screen must still show.
  const engineArabic = 'التحجيم المطلوب (fit) غير مدعوم في هذه الطابعة.';
  const tableEnglish = 'The requested scaling (fit) is not supported on this printer.';

  Map<String, dynamic> plan({required List<Object?> reasons}) => {
        'ok': true,
        'chosenPrinterId': '',
        'chosenPrinterName': '',
        'needsUserConfirmation': false,
        'rejected': [
          {'printerId': 'p1', 'name': 'Office LaserJet', 'reasons': reasons},
        ],
      };

  Map<String, dynamic> scalingReason() => {
        'code': 'SCALING_UNSUPPORTED',
        'text': engineArabic,
        'params': {'mode': 'fit'},
      };

  Future<void> pump(WidgetTester tester, String language, Map<String, dynamic> payload) async {
    tester.view.physicalSize = const Size(900, 2000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(language),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: PrintDecisionPanel(
          load: () async => PrintDecisionVm.fromMap(payload),
          selectedPrinterId: 'p1',
          onUsePrinter: (_) {},
          onLoaded: (_) {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  /// Every line the panel paints, with the bidi isolates stripped: the screen wraps an Arabic line's
  /// Latin run in isolate marks, so a substring match has to look past them.
  List<String> shown(WidgetTester tester) => [
        for (final t in tester.widgetList<Text>(find.byType(Text)))
          (t.data ?? '').replaceAll(RegExp('[\u2066-\u2069]'), ''),
      ];

  testWidgets('the Arabic screen shows the engine sentence word for word', (tester) async {
    await pump(tester, 'ar', plan(reasons: [scalingReason()]));
    expect(shown(tester), contains(engineArabic));
    expect(shown(tester).any((s) => s.contains('requested scaling')), isFalse,
        reason: 'an Arabic screen shows no English from the table');
  });

  testWidgets('the English screen shows the English, and no Arabic', (tester) async {
    await pump(tester, 'en', plan(reasons: [scalingReason()]));
    expect(shown(tester), contains(tableEnglish));
    expect(shown(tester).any((s) => s.contains('التحجيم')), isFalse,
        reason: 'an English screen shows no Arabic from the host');
  });

  testWidgets('a key this build has no words for is shown as the host wrote it', (tester) async {
    await pump(tester, 'en', plan(reasons: [
      {'code': 'SOME_FUTURE_KEY', 'text': 'The printer said no for its own reason.', 'params': <String, String>{}},
    ]));
    expect(shown(tester), contains('The printer said no for its own reason.'));
    expect(shown(tester).any((s) => s.contains('SOME_FUTURE_KEY')), isFalse);
  });

  testWidgets('a host that still sends a bare sentence is shown as it always was', (tester) async {
    await pump(tester, 'ar', plan(reasons: [engineArabic]));
    expect(shown(tester), contains(engineArabic));
  });
}
