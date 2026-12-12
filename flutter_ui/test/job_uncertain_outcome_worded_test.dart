import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// 50.65: a job that may have printed tells the reader so in the reader's language.
///
/// The host composes that sentence in English (SendWriteTracker.kt:54-56) and the row carries no key, so the history
/// line printed the host's English verbatim - on the row where being understood matters most. The uncertain outcome is
/// a class this build knows, so the line is worded from the job's state: the Arabic is the host's own label for the
/// class (PrintErrorClassifier.UNCERTAIN_OUTCOME.labelAr) and the English is this screen's. The sentence is never parsed
/// for the class, and a job in another state keeps whatever the host recorded.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

const String _hostEnglish =
    'Prepared file: the send stopped after data reached the printer, so it may have printed. TimeoutException';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> job(String id, String status, {String explanation = _hostEnglish}) => <String, dynamic>{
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
        'explanation': explanation,
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> jobs) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': jobs, 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> mount(WidgetTester t, TolbaBridge b, String lang) async {
    t.view.physicalSize = const Size(900, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('an Arabic row words the uncertain class in Arabic, not the host English', (t) async {
    final b = await boot([job('u', 'unknown')]);
    await mount(t, b, 'ar');
    expect(find.text('نتيجة الإرسال غير مؤكدة؛ قد تكون الصفحات طُبعت'), findsOneWidget);
    expect(find.textContaining('the send stopped after data reached the printer'), findsNothing,
        reason: 'the English host sentence is the defect this removes');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('an English row words it in English', (t) async {
    final b = await boot([job('u', 'unknown')]);
    await mount(t, b, 'en');
    expect(find.text('The send outcome is unconfirmed; the pages may have printed.'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a job in another state keeps what the host recorded', (t) async {
    final b = await boot([job('c', 'completed', explanation: 'Sent to the printer.')]);
    await mount(t, b, 'ar');
    expect(find.text('Sent to the printer.'), findsOneWidget,
        reason: 'only the uncertain class is worded from the state');
    expect(find.text('نتيجة الإرسال غير مؤكدة؛ قد تكون الصفحات طُبعت'), findsNothing);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
