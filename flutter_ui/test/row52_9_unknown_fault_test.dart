import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Row 52.9, second half: "an unknown message is shown as plain text, with no
/// guessing."
///
/// The job screen is safe here by fall-through, not by decision:
/// `_humanReadableError` ends with `return reason;`, so a reason it cannot
/// classify reaches the user exactly as the printer said it. Nothing in the
/// code says that is deliberate, and nothing would notice if it stopped.
///
/// Mutation that must turn the first test red: replace `return reason;` with a
/// friendly localized line (e.g. `return l10n.liveErrUnexpected;`). If that
/// mutation leaves the test green, this test is not holding the row.
///
/// Ceiling: this runs the Dart screen against a mocked method channel. It is not
/// the host, and a green run here is not a green CI.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job({required String reason, String explanation = ''}) =>
      <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'Doc',
        'printerName': 'Office',
        'status': 'failed',
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 5,
        'progress': 0.0,
        'explanation': explanation,
        'failureReason': reason,
        'canRetry': true,
        'canCancel': false,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridgeWith(String reason) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(reason: reason)],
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

  testWidgets('a reason the app cannot classify is shown exactly as the printer sent it',
      (t) async {
    const raw = 'SERVICE_CALL_0421';
    final b = await bridgeWith(raw);
    try {
    await mount(t, b, <AppSection>[]);

    // The user sees the printer's own code, not a friendly substitute.
    expect(find.textContaining(raw), findsOneWidget);

    // And no explanation is invented on top of it. The fault line is mounted
    // (its key is in the tree) but paints nothing when it has no fault key to
    // explain, so the assertion is about what it renders, not whether it exists.
    expect(
      find.descendant(
        of: find.byKey(const ValueKey('job-fault-j1')),
        matching: find.byType(Text),
      ),
      findsNothing,
    );
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('the app\'s own transport dump never reaches the user as the reason', (t) async {
    const dump = 'IPP Print-Job failed: Bad Request [class=client-error, http=400, ipp=invalid]';
    final b = await bridgeWith(dump);
    try {
      await mount(t, b, <AppSection>[]);

      // The dump is machine output, not a message a printer sent: neither its
      // prefix nor its markers reach the screen.
      expect(find.textContaining('IPP Print-Job failed'), findsNothing);
      expect(find.textContaining('class='), findsNothing);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });

  testWidgets('a reason the app does classify is reworded, so the fall-through is the only raw path',
      (t) async {
    final b = await bridgeWith('PAPER_JAM');
    try {
    await mount(t, b, <AppSection>[]);

    // The raw token does not reach the user when the app knows what it means.
    expect(find.textContaining('PAPER_JAM'), findsNothing);
    } finally {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
