import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// Row 50.97: the decision surface carries both languages for a reason the host can phrase, and the
/// panel shows the one the screen is in instead of Arabic text inside an English screen.
///
/// Reach: these mount the real PrintDecisionPanel with the shape the host now sends (code, params and
/// both sentences on a reason; text/textEn on a warning). If the panel goes back to printing the
/// Arabic field directly, the English cases fail. If it starts using the host's sentence for a code it
/// already has words for, the known-code case fails.
const _arReason = 'لا درج معلن يحمل الورق المطلوب.';
const _enReason = 'No declared tray carries the paper that was asked for.';
const _arWarning = 'الطابعة لم تؤكد دعم الطباعة الملونة.';
const _enWarning = 'The printer did not confirm that it supports colour printing.';

PrintDecisionVm _plan({
  String code = 'TRAY_MATCHES_NOTHING',
  String textAr = _arReason,
  String textEn = _enReason,
  String warningEn = _enWarning,
  Map<String, String> params = const <String, String>{},
}) =>
    PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'pBest',
      'chosenPrinterName': 'Best Printer',
      'needsUserConfirmation': false,
      'warnings': [
        {'code': 'COLOR_UNCONFIRMED', 'text': _arWarning, 'textEn': warningEn, 'source': 'ipp'},
      ],
      'rejected': [
        {
          'printerId': 'pMine',
          'name': 'My Printer',
          'reasons': [
            {'code': code, 'text': textAr, 'textEn': textEn, 'params': params},
          ],
        },
      ],
    })!;

Widget _host(PrintDecisionVm d, String language) => MaterialApp(
      locale: Locale(language),
      // Without the app's own delegates the framework resolves every locale to en, and the Arabic
      // case would pass while testing nothing.
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintDecisionPanel(
            load: () async => d,
            selectedPrinterId: 'pMine',
            onUsePrinter: (_) {},
            onLoaded: (_) {},
          ),
        ),
      ),
    );

void main() {
  testWidgets('English screen: the reason is the English sentence, not the Arabic one', (t) async {
    await t.pumpWidget(_host(_plan(), 'en'));
    await t.pumpAndSettle();
    expect(find.textContaining(_enReason), findsOneWidget);
    expect(find.textContaining(_arReason), findsNothing);
  });

  testWidgets('Arabic screen: the reason is the Arabic sentence, not the English one', (t) async {
    await t.pumpWidget(_host(_plan(), 'ar'));
    await t.pumpAndSettle();
    expect(find.textContaining(_arReason), findsOneWidget);
    expect(find.textContaining(_enReason), findsNothing);
  });

  testWidgets('no English from the host: the Arabic is shown, never a blank line', (t) async {
    await t.pumpWidget(_host(_plan(textEn: ''), 'en'));
    await t.pumpAndSettle();
    expect(find.textContaining(_arReason), findsOneWidget);
  });

  testWidgets('a warning says itself in the screen language too', (t) async {
    await t.pumpWidget(_host(_plan(), 'en'));
    await t.pumpAndSettle();
    expect(find.textContaining(_enWarning), findsOneWidget);
    expect(find.textContaining(_arWarning), findsNothing);
  });

  testWidgets('a code the app has words for keeps the app\'s wording, not the host sentence', (t) async {
    // The panel's own vocabulary wins where it exists; the host's pair is the fallback, not a rival.
    await t.pumpWidget(_host(
      _plan(code: 'SCALING_UNSUPPORTED', params: const {'mode': 'fit'}),
      'en',
    ));
    await t.pumpAndSettle();
    expect(find.textContaining(_enReason), findsNothing);
    expect(find.textContaining(_arReason), findsNothing);
    expect(find.textContaining('fit'), findsWidgets);
  });
}
