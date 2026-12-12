import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// The uncertain outcome, witnessed on the row rather than in the function that words it.
///
/// A job whose result the printer never confirmed is the one case where the person must be told that their pages may
/// or may not have printed. The words exist (job_result_presentation.dart) and a unit test pins them
/// (job_uncertain_marking_test.dart), but nothing read them off the screen. This does: it mounts the history screen
/// with an unconfirmed job and reads the mark and the explanation as drawn, in both languages, and it checks that a
/// confirmed job does not carry the mark.
///
/// What it does NOT cover: the printer's own reporting, or the recovery flow that acts on uncertain units.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String status) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': 'report.pdf',
        'printerName': 'Office HP',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '2026-12-12 09:00:00',
        'fileType': 'pdf',
        'pagesPrinted': 2,
        'totalPages': 4,
        'progress': 0.5,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> jobs) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': jobs, 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Widget host(TolbaBridge b, String lang) => MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
      );

  Future<void> mount(WidgetTester tester, TolbaBridge b, String lang) async {
    tester.view.physicalSize = const Size(900, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(host(b, lang));
    await tester.pumpAndSettle();
  }

  testWidgets('an unconfirmed job is marked and explained on its row, in Arabic', (tester) async {
    final b = await boot([job('u', 'unknown')]);
    await mount(tester, b, 'ar');
    // The mark and the sentence, as drawn: the words a person reads, not the function's return value.
    expect(find.text('النتيجة غير مؤكدة'), findsWidgets);
    // This assertion used to pin the short "check the paper before printing again" sentence under the badge. That line
    // was removed on purpose: the class sentence below it is the one that changes what a person does next, and two
    // versions of one fact on one row read as a defect. The row says it once, and this reads that once.
    expect(find.text('نتيجة الإرسال غير مؤكدة؛ قد تكون الصفحات طُبعت'), findsWidgets);
    expect(find.textContaining('تحقق من الورق قبل إعادة الطباعة'), findsNothing,
        reason: 'the short restatement of the badge is gone by design');
    b.dispose();
  });

  testWidgets('the same row in English', (tester) async {
    final b = await boot([job('u', 'unknown')]);
    await mount(tester, b, 'en');
    expect(find.text('Result not confirmed'), findsWidgets);
    // Same removal in English: the class sentence carries the decision, the badge already carries the mark.
    expect(find.text('The send outcome is unconfirmed; the pages may have printed.'), findsWidgets);
    expect(find.textContaining('Check the paper before printing again'), findsNothing);
    b.dispose();
  });

  testWidgets('a confirmed job carries no uncertain mark', (tester) async {
    final b = await boot([job('c', 'completed')]);
    await mount(tester, b, 'en');
    expect(find.text('Result not confirmed'), findsNothing);
    b.dispose();
  });
}
