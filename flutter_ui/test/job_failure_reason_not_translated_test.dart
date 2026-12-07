import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// The failure banner on the live job screen, and the one translation it must not make.
///
/// The banner runs the job's failureReason through _humanReadableError. That table can state a
/// printer condition truthfully - a jam is a jam - but it cannot state an outcome: a timeout reads
/// the same whether it happened before the first byte or after the body was flushed, and the second
/// case may already be on paper. The translated timeout ("Connection timed out. The printer isn't
/// responding right now.") says the printer is idle and invites a retry, which is a confident lie
/// about a job that may have printed. So a timeout is left in the transport's own words, and the
/// causes the table can state without implying an outcome are still translated.
///
/// Mutations that must turn this red: put the timeout branch back in _humanReadableError; make the
/// helper return the reason before consulting the table; drop the paper-jam branch.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> failedJob(String reason) => {
        'id': 'j1',
        'traceId': 't1',
        'documentName': 'Report.pdf',
        'printerName': 'Office HP',
        'status': 'failed',
        'protocol': 'IPP',
        'createdAtText': '2026-12-07 09:00:00',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 1,
        'progress': 0.0,
        'explanation': '',
        'failureReason': reason,
        'canRetry': false,
        'canCancel': false,
        'statusSource': 'CLIENT',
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

  Future<void> mount(WidgetTester t, TolbaBridge b) async {
    t.view.physicalSize = const Size(900, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b)),
    ));
    await t.pump(const Duration(milliseconds: 300));
  }

  testWidgets('a timeout is left in the transport words, never softened into a reassurance', (t) async {
    final b = await boot([failedJob('Read timed out')]);
    try {
      await mount(t, b);
      expect(find.textContaining('Read timed out'), findsWidgets,
          reason: 'the reason the user reads is the one the transport gave');
      expect(find.textContaining('Connection timed out'), findsNothing,
          reason: 'the printer is not known to be idle: the body may already have been sent');
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('a cause the table can state without implying an outcome is still translated', (t) async {
    final b = await boot([failedJob('client-error: paper jam in tray 2')]);
    try {
      await mount(t, b);
      expect(find.textContaining('Alert:'), findsWidgets,
          reason: 'a jam is a jam; the table still speaks for it');
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
