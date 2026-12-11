import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/reprint.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Row 11.8: a reprint the app refused is said as a refusal, not as a failure.
///
/// The host half of this row is witnessed elsewhere - submissionToastText, and Row11_8RefusedIsNotSaidAsFailureTest
/// proves the toast carries no key and no failure prefix. What was never witnessed is the wording a person reads on
/// the screen that offers reprint: job_history_screen puts reprintOutcomeText's answer in a snackbar, and that
/// function returned the host's own sentence when one came with the refusal, and the failure line when none did.
///
/// The mutations that must turn these red: collapse `refused` back onto `failed`, or put `o.message` back in front
/// of the person.
void main() {
  const hostSentence = 'إعادة الطباعة غير مسموح بها لهذه المهمة';

  test('a refusal is said as a refusal, in both languages, and never with the host sentence', () {
    for (final lang in const ['ar', 'en']) {
      for (final code in const [ReprintCode.notAllowed, ReprintCode.needsConfirmation]) {
        final withMessage = reprintOutcomeText(lang, ReprintOutcome(sent: false, code: code, message: hostSentence));
        final withoutMessage = reprintOutcomeText(lang, ReprintOutcome(sent: false, code: code));
        final failure = reprintText(lang, 'failed');
        expect(withMessage, reprintText(lang, 'refused'), reason: '$code in $lang');
        expect(withoutMessage, reprintText(lang, 'refused'), reason: '$code in $lang');
        expect(withMessage.contains(hostSentence), isFalse, reason: 'the host sentence reached the screen: $withMessage');
        expect(withMessage, isNot(failure), reason: 'a refusal was said as a failure in $lang');
        expect(withMessage.contains('REPRINT'), isFalse, reason: 'a token reached the screen: $withMessage');
      }
    }
  });

  test('a genuine send failure still reads as a failure, so the two are not collapsed', () {
    for (final lang in const ['ar', 'en']) {
      final said = reprintOutcomeText(lang, const ReprintOutcome(sent: false, code: ReprintCode.failed));
      expect(said, reprintText(lang, 'failed'));
      expect(said, isNot(reprintText(lang, 'refused')));
    }
  });

  test('the refusal line says nothing was sent, in both languages', () {
    expect(reprintText('en', 'refused'), contains('Nothing was sent'));
    expect(reprintText('ar', 'refused'), contains('لم يُرسل'));
    expect(reprintText('ar', 'refused'), isNot(reprintText('en', 'refused')));
  });

  // The function returning the right string into the wrong place is the defect this row is about, so the last
  // witness is the screen: the reprint button on the history tile, and the snackbar a person actually reads.
  testWidgets('the screen shows the refusal line, not the host sentence and not the failure line', (tester) async {
    TestWidgetsFlutterBinding.ensureInitialized();
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));
    final job = <String, Object?>{
      'id': 'a', 'traceId': 't-a', 'documentName': 'Doc a', 'printerName': 'Office HP',
      'status': 'completed', 'protocol': 'IPP', 'createdAtText': '2026-11-04 09:00:00',
      'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 1, 'progress': 1.0,
      'explanation': '', 'failureReason': '', 'canRetry': false, 'canCancel': false,
      'statusSource': 'PRINTER',
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': [job], 'settings': const {}};
      if (c.method == 'getReprintDecision') {
        return {'ok': true, 'allowed': true, 'needsConfirmation': false, 'reasonAr': ''};
      }
      if (c.method == 'reprintJob') {
        return {'ok': false, 'code': 'REPRINT_NOT_ALLOWED', 'message': hostSentence};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await tester.pump(const Duration(milliseconds: 500));
    // The button is the screen's own reprint handler; invoking it directly keeps this about the wording the screen
    // produces rather than about hit-testing an icon in a scrolling row.
    final button = tester.widget<IconButton>(find.byKey(const Key('history-reprint-a')));
    expect(button.onPressed, isNotNull, reason: 'the reprint button is disabled, so nothing could be read');
    button.onPressed!();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final shown = tester.widgetList<Text>(find.descendant(of: find.byType(SnackBar), matching: find.byType(Text)))
        .map((t) => t.data ?? '').join('\n');
    expect(shown, contains(reprintText('en', 'refused')), reason: 'the snackbar said: $shown');
    expect(shown.contains(hostSentence), isFalse, reason: 'the host sentence reached the snackbar: $shown');
    expect(shown.contains(reprintText('en', 'failed')), isFalse, reason: 'a refusal was said as a failure: $shown');
    b.dispose();
  });

  // The pre-check branches, on the screen a person actually reads: 50.67 owns the decision, but the words are this
  // app's, and both branches used to show the host's Arabic sentence on whatever language the screen was in.
  testWidgets('on an English screen neither pre-check branch shows the host Arabic', (tester) async {
    TestWidgetsFlutterBinding.ensureInitialized();
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));
    final job = <String, Object?>{
      'id': 'a', 'traceId': 't-a', 'documentName': 'Doc a', 'printerName': 'Office HP',
      'status': 'completed', 'protocol': 'IPP', 'createdAtText': '2026-11-04 09:00:00',
      'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 1, 'progress': 1.0,
      'explanation': '', 'failureReason': '', 'canRetry': false, 'canCancel': false,
      'statusSource': 'PRINTER',
    };
    var allowed = false;
    var needsConfirmation = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': [job], 'settings': const {}};
      if (c.method == 'getReprintDecision') {
        return {
          'ok': true,
          'allowed': allowed,
          'needsConfirmation': needsConfirmation,
          'reasonAr': hostSentence,
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await tester.pump(const Duration(milliseconds: 500));

    // Branch 1: the host says no.
    tester.widget<IconButton>(find.byKey(const Key('history-reprint-a'))).onPressed!();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final refused = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? '').join('\n');
    expect(refused.contains(reprintText('en', 'notAllowed')), isTrue, reason: refused);
    expect(refused.contains(hostSentence), isFalse, reason: 'host Arabic on an English screen: $refused');

    // Branch 2: the host asks first, and the sheet it opens is worded by the app too.
    allowed = true;
    needsConfirmation = true;
    tester.widget<IconButton>(find.byKey(const Key('history-reprint-a'))).onPressed!();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final sheet = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? '').join('\n');
    expect(sheet.contains(reprintText('en', 'confirmBody')), isTrue, reason: sheet);
    expect(sheet.contains(hostSentence), isFalse, reason: 'host Arabic in the confirm sheet: $sheet');
    b.dispose();
  });
}
