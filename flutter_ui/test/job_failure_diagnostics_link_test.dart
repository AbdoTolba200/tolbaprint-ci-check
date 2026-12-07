import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Row 50.49, the half that is true today: a failed job shows one understandable
/// sentence and a link that opens the full diagnostics. The link lives in the failure card
/// (FailureRerouteCard) since the inline block was replaced, so this test finds it there.
///
/// This is a screen test on purpose. A test that mounts a button proves the
/// button and nothing else; this one mounts the real LiveJobScreen and fails by
/// name if the link is removed from the failure block, which is the failure that
/// left 50.49's card unmounted while its own test stayed green.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job({required String status}) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'Doc',
        'printerName': 'Office',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 5,
        'progress': 0.0,
        'explanation': '',
        'failureReason': 'PAPER_JAM',
        'canRetry': true,
        'canCancel': false,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridgeWith(String status) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(status: status)],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    return b;
  }

  Future<void> mount(WidgetTester t, TolbaBridge b, List<AppSection> seen) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b, setSection: seen.add)),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('a failed job offers the full diagnostics, and the link goes there',
      (t) async {
    final b = await bridgeWith('failed');
    final seen = <AppSection>[];
    try {
      await mount(t, b, seen);
      expect(find.byKey(const Key('failure-diagnostics')), findsOneWidget,
          reason: 'the failure card carries the link');
      expect(find.text('Open full diagnostics'), findsOneWidget);
      await t.tap(find.byKey(const Key('failure-diagnostics')));
      await t.pumpAndSettle();
      expect(seen, <AppSection>[AppSection.diagnostics]);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('a job that has not failed carries no such link', (t) async {
    final b = await bridgeWith('printing');
    final seen = <AppSection>[];
    try {
      await mount(t, b, seen);
      expect(find.byKey(const Key('failure-diagnostics')), findsNothing);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
