import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.68: a job the printer never confirmed is marked with a label and a
/// short explanation, not shown as plain success or failure.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String status, String source) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': 'Doc $id',
        'printerName': 'Office HP',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '2026-11-04 09:00:00',
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 1,
        'progress': 1.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
        'statusSource': source,
      };

  Future<void> pump(WidgetTester t, List<Map<String, dynamic>> jobs, {String lang = 'ar'}) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': jobs, 'settings': const {}};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    b.dispose();
  }

  testWidgets('row 68: completed without printer confirmation is labelled unconfirmed', (t) async {
    await pump(t, [job('a', 'completed', '')]);
    expect(find.textContaining('غير مؤكدة'), findsOneWidget);
    expect(find.text('مؤكدة من الطابعة'), findsNothing);
  });

  testWidgets('row 68: completed and confirmed by the printer is not labelled unconfirmed', (t) async {
    await pump(t, [job('a', 'completed', 'PRINTER')]);
    expect(find.text('مؤكدة من الطابعة'), findsOneWidget);
    expect(find.textContaining('غير مؤكدة'), findsNothing);
  });

  testWidgets('row 68: a failed job gets no unconfirmed label', (t) async {
    await pump(t, [job('a', 'failed', '')]);
    expect(find.textContaining('غير مؤكدة'), findsNothing);
  });

  testWidgets('row 68: the label reads in English too', (t) async {
    await pump(t, [job('a', 'completed', '')], lang: 'en');
    expect(find.textContaining('Unconfirmed'), findsOneWidget);
  });
}
