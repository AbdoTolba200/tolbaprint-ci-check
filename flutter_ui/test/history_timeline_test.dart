// 50.65: the history reads as a dated timeline. One heading per day, in the
// app's one date format, and a job whose time cannot be read gets its own
// heading instead of being guessed into a day it cannot prove.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> job(String id, String at) => {
        'id': id,
        'traceId': 't-$id',
        'documentName': 'Doc $id',
        'printerName': 'Office HP',
        'status': 'completed',
        'protocol': 'IPP',
        'createdAtText': at,
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 1,
        'progress': 1.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  testWidgets('50.65: one heading per day, and no guessed day for a bad time',
      (t) async {
    t.view.physicalSize = const Size(800, 4000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final jobs = [
      job('a', '2026-11-04 09:00:00'),
      job('b', '2026-11-04 08:00:00'),
      job('c', '2026-11-03 07:00:00'),
      job('d', 'yesterday'),
    ];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const <Map<String, dynamic>>[],
          'jobs': jobs,
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: bridge, setSection: (_) {})),
    ));
    await t.pumpAndSettle();

    // Two days, two headings, each written once.
    expect(find.byKey(const Key('history-day-2026-11-4')), findsOneWidget);
    expect(find.byKey(const Key('history-day-2026-11-3')), findsOneWidget);
    // The day is written in the app's one date format, not as raw text.
    expect(
      find.text(formatDate(DateTime(2026, 11, 4), bridge.numerals.value)),
      findsOneWidget,
    );
    // A job whose time cannot be read is not filed under a day it cannot prove.
    expect(find.byKey(const Key('history-day-unknown')), findsOneWidget);
    expect(
      t.getTopLeft(find.byKey(const Key('history-day-unknown'))).dy,
      greaterThan(t.getTopLeft(find.byKey(const Key('history-day-2026-11-3'))).dy),
      reason: 'the undated job sorts last, so its heading comes last',
    );
    bridge.dispose();
  });
}
