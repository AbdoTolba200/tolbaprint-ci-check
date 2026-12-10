import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// Row 34.26: the margin the job will actually carry, said on the plan.
///
/// The host has been sending marginNote and marginNoteEn all along and nothing in the app read
/// either one, so the sentence existed on the wire and never reached a screen. These mount the real
/// panel and assert the line is drawn, in the language of the screen, and that nothing is drawn when
/// the engine said nothing.
// Deliberately without digits or Latin runs: a mixed-direction line is drawn as several spans
// (BidiText), and a plain text finder cannot see inside them. The mixed case is covered by the key.
const _arNote = 'طُبِّق هامش أصغر بدل الهامش المطلوب.';
const _enNote = 'Applied a smaller margin instead of the one you asked for.';

PrintDecisionVm _plan({String noteAr = _arNote, String noteEn = _enNote}) =>
    PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'pBest',
      'chosenPrinterName': 'Best Printer',
      'needsUserConfirmation': false,
      'marginNote': noteAr,
      'marginNoteEn': noteEn,
    })!;

Widget _host(PrintDecisionVm d, String language) => MaterialApp(
      locale: Locale(language),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintDecisionPanel(
            load: () async => d,
            selectedPrinterId: 'pBest',
            onUsePrinter: (_) {},
            onLoaded: (_) {},
          ),
        ),
      ),
    );

void main() {
  testWidgets('English screen: the margin note is the English sentence', (t) async {
    await t.pumpWidget(_host(_plan(), 'en'));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-margin-note')), findsOneWidget);
    expect(find.textContaining(_enNote), findsOneWidget);
    expect(find.textContaining(_arNote), findsNothing);
  });

  testWidgets('Arabic screen: the margin note is the Arabic sentence', (t) async {
    await t.pumpWidget(_host(_plan(), 'ar'));
    await t.pumpAndSettle();
    expect(find.textContaining(_arNote), findsOneWidget);
    expect(find.textContaining(_enNote), findsNothing);
  });

  testWidgets('a mixed-direction note is still drawn, once', (t) async {
    // The realistic shape: Arabic with a number and a unit in it. BidiText draws it as runs, so the
    // assertion here is that the line exists rather than how it is split.
    await t.pumpWidget(_host(_plan(noteAr: 'طُبِّق هامش 8 مم بدل 12 مم التي طلبتها.'), 'ar'));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-margin-note')), findsOneWidget);
  });

  testWidgets('nothing to say: no line at all, not an empty one', (t) async {
    await t.pumpWidget(_host(_plan(noteAr: '', noteEn: ''), 'en'));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-margin-note')), findsNothing);
  });
}
