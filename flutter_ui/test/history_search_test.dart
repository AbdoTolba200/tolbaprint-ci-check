import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.66: history search and filter by printer, document type, result and
/// date. Printer, type and date go through the search box; result goes through
/// the status pills.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String printer, String type, String status, String at) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': 'Doc $id',
        'printerName': printer,
        'status': status,
        'protocol': 'IPP',
        'createdAtText': at,
        'fileType': type,
        'pagesPrinted': 1,
        'totalPages': 1,
        'progress': 1.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  Future<TolbaBridge> boot() async {
    final jobs = [
      job('a', 'Office HP', 'pdf', 'completed', '2026-11-04 09:00:00'),
      job('b', 'Lab Epson', 'docx', 'completed', '2026-11-05 10:00:00'),
      job('c', 'Office HP', 'jpg', 'failed', '2026-11-06 11:00:00'),
    ];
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

  Future<void> search(WidgetTester t, String q) async {
    await t.enterText(find.byType(TextField), q);
    await t.pump(const Duration(milliseconds: 400));
    await t.pumpAndSettle();
  }

  testWidgets('row 66: filter by printer, type, date and result', (t) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();

    // The filter pills sit inside the folded filter control now; open it so the
    // screen matches the state these assertions were written against.
    await t.tap(find.byKey(const Key('history-filters-toggle')));
    await t.pumpAndSettle();
    int docs() => find.textContaining('Doc ').evaluate().length;
    expect(docs(), 3);

    await search(t, 'Lab Epson'); // printer
    expect(find.text('Doc b'), findsOneWidget);
    expect(docs(), 1);

    await search(t, 'jpg'); // document type
    expect(find.text('Doc c'), findsOneWidget);
    expect(docs(), 1);

    await search(t, '2026-11-04'); // date
    expect(find.text('Doc a'), findsOneWidget);
    expect(docs(), 1);

    await search(t, ''); // result, through the status pills
    await t.tap(find.text('الفاشلة'));
    await t.pumpAndSettle();
    expect(find.text('Doc c'), findsOneWidget);
    expect(docs(), 1);

    // Result and printer together.
    await search(t, 'Lab');
    expect(docs(), 0);
    b.dispose();
  });
}
