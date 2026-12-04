import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Layout sweep, batch 1 (rows 19.1/19.3): live job and job history at 320x640, in ar and en,
/// at normal and 2x text scale. Any layout exception (tester.takeException) fails the test.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job(String id, String status, {bool cancel = false, bool retry = false}) => {
        'id': id, 'traceId': 't$id', 'documentName': 'A fairly long document name for the quarterly report.pdf',
        'printerName': 'Office LaserJet Pro M404dn', 'status': status, 'protocol': 'IPP',
        'createdAtText': '2026-12-04 14:00', 'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 5, 'progress': 0.2,
        'explanation': 'The printer is working on this job and reported no problem so far.',
        'failureReason': status == 'failed' ? 'The printer reported a paper jam in tray 2.' : '',
        'canRetry': retry, 'canCancel': cancel, 'truthfulEstimate': false, 'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office LaserJet Pro M404dn', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': [job('j1', 'printing', cancel: true), job('j2', 'failed', retry: true), job('j3', 'completed')],
          'settings': const {},
        };
      }
      if (c.method == 'getPresetAdjustmentsForJob') {
        return {'jobId': 'j1', 'recorded': true, 'adjustments': [
          {'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'This printer has no duplex unit, so it prints one side.'}
        ]};
      }
      throw MissingPluginException('unhandled ${c.method}');
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    return b;
  }

  Future<void> run(WidgetTester t, String lang, double scale, Widget Function(TolbaBridge) screen) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridge();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (context, child) => MediaQuery(data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)), child: child!),
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    final e = t.takeException();
    await t.pumpWidget(const SizedBox());
    b.dispose();
    expect(e, isNull);
  }

  for (final lang in ['en', 'ar']) {
    for (final scale in [1.0, 2.0]) {
      testWidgets('Layout320LiveJobHasNoLayoutException_${lang}_x$scale', (t) async {
        await run(t, lang, scale, (b) => LiveJobScreen(bridge: b, setSection: (_) {}));
      });
      testWidgets('Layout320JobHistoryHasNoLayoutException_${lang}_x$scale', (t) async {
        await run(t, lang, scale, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}));
      });
    }
  }
}
