import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// The heading of a finished job must not claim it worked.
///
/// Every terminal status shares one subtitle (live_job_screen.dart:276), so that subtitle has to be true
/// for a failed job and for a cancelled one as well as for a completed one. The English sentence is
/// neutral ("Processing finished"). The Arabic one said "انتهت عملية المعالجة بنجاح" - the processing
/// finished successfully - which is the app telling an Arabic reader the opposite of what the ring and
/// the failure banner below it say, in the largest text on the screen.
///
/// This test is written as a screen test on purpose: the string is only wrong where it is shown, and the
/// first test fails by name if a future edit puts a success claim back into that heading. The third test
/// guards the generated localizations, so regenerating from an unfixed arb goes red here rather than in
/// a user's hands.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  // What the Arabic heading says now: neutral, the same fact the English states.
  const neutral = 'انتهت المعالجة';
  // What it said before: a success claim, which is false for a failed or cancelled job.
  const successClaim = 'انتهت عملية المعالجة بنجاح';

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job(String status) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'مستند',
        'printerName': 'مكتب',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 5,
        'progress': 0.0,
        'explanation': '',
        'failureReason': status == 'failed' ? 'PAPER_JAM' : '',
        'canRetry': false,
        'canCancel': false,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> mountArabic(WidgetTester t, String status) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'مكتب', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(status)],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b)),
    ));
    await t.pumpAndSettle();
    return b;
  }

  testWidgets('a failed job in Arabic is headed with the neutral sentence, not a success',
      (t) async {
    final b = await mountArabic(t, 'failed');
    try {
      expect(find.text(neutral), findsOneWidget,
          reason: 'the terminal heading states that the processing ended');
      expect(find.text(successClaim), findsNothing,
          reason: 'a failed job must not be headed "finished successfully"');
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('a cancelled job in Arabic is headed the same way', (t) async {
    final b = await mountArabic(t, 'cancelled');
    try {
      expect(find.text(neutral), findsOneWidget);
      expect(find.text(successClaim), findsNothing,
          reason: 'one subtitle is shared by every terminal status, so it cannot assert success');
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  test('the generated Arabic subtitle carries no success claim', () async {
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(ar.liveTerminalSub.trim().isEmpty, isFalse);
    // The claim that was wrong. Pinning its absence means a regeneration from an unfixed arb, or a
    // well-meaning edit that adds "successfully" back, fails here instead of lying to a reader.
    expect(ar.liveTerminalSub.contains('بنجاح'), isFalse,
        reason: 'the Arabic terminal heading must not claim success: ${ar.liveTerminalSub}');
    expect(en.liveTerminalSub.toLowerCase().contains('success'), isFalse,
        reason: 'the English terminal heading must stay neutral: ${en.liveTerminalSub}');
  });
}
