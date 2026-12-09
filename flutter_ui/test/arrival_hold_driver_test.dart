import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// The two places where being wrong is expensive.
///
/// 1. A claim the host refused is not a send. If this side recorded one anyway, the app would tell the
///    user a document printed that never left the phone, and the duplicate-send guard the whole
///    feature rests on would be a sentence rather than a behaviour.
/// 2. The hold is offered only on a job that has not started. A control that is offered where the host
///    will refuse it is a promise the engine cannot keep; the line that replaces it is information.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
final t0 = DateTime.utc(2026, 12, 9, 9, 0);

/// A host that refuses every release. Faked at the one place the bridge asks, so the refusal is the
/// only thing being tested.
class _RefusingBridge extends TolbaBridge {
  int releaseCalls = 0;

  @override
  Future<bool> releaseHeldPrintJob(String holdId, {required String holdMode}) async {
    releaseCalls++;
    return false;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job(String status) => <String, dynamic>{
        'id': 'j1',
        'traceId': 't',
        'documentName': 'Document',
        'printerName': 'Office',
        'status': status,
        'protocol': 'IPP',
        'createdAtText': '',
        'fileType': 'pdf',
        'pagesPrinted': 0,
        'totalPages': 5,
        'progress': 0.0,
        'explanation': '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': true,
        'truthfulEstimate': false,
        'statusSource': 'PRINTER',
      };

  /// The live screen with one job in [status], on the English strings this test asserts.
  Future<TolbaBridge> mount(WidgetTester t, String status) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': <Map<String, dynamic>>[job(status)],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    // The hold control sits well down the list, and a ListView does not build what it cannot reach.
    t.view.physicalSize = const Size(900, 4200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b)),
    ));
    await t.pumpAndSettle();
    // Handed back so the test can dispose it inside its own body: bootstrap starts the poll timer and
    // the binding checks for pending timers at the end of the body, before any tear-down runs.
    return b;
  }

  test('a refused claim is not a send', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async =>
            call.method == 'holdJobUntilCondition'
                ? <String, dynamic>{'holdId': 'h1'}
                : null);
    final bridge = _RefusingBridge();
    final id = await bridge.holdJobUntilCondition(
        jobId: 'j1', condition: HoldCondition.network('Office'));
    expect(id, 'h1');
    final hold = bridge.arrivalHoldOn('j1');
    expect(hold, isNotNull, reason: 'the hold the host took is the hold this side drives');
    // The model claims the send, exactly as it does when a signal matches.
    expect(hold!.onSignal(const HoldSignal.network('Office'), t0), isTrue);
    expect(hold.status, HoldStatus.sending);

    expect(await bridge.claimArrivalHold(hold, 'condition_met'), isFalse);
    expect(bridge.releaseCalls, 1);

    // Fails if markSent runs on a refusal: the status would read sent and the screen would say the
    // document went to the printer.
    expect(hold.status, HoldStatus.refused);
    // Fails if the claim is left standing: the log would still say send_claimed after a host said no.
    expect(hold.log.map((e) => e.event),
        ['held', 'condition_met', 'claim_refused'],
        reason: 'the claim is withdrawn, not left standing as a send');
    expect(hold.log.any((e) => e.event == 'sent'), isFalse);
    expect(bridge.lastBridgeError, contains('Nothing was sent'));
    // Fails if a refused hold is kept: it would be offered a second claim the host would refuse again.
    expect(bridge.arrivalHoldOn('j1'), isNull);
  });

  testWidgets('the hold is offered only on a job that has not started',
      (WidgetTester tester) async {
    final b = await mount(tester, 'printing');
    try {
      // Fails if the gate is removed: a job already on the wire would be offered a hold the host refuses.
      expect(find.byType(HoldUntilSection), findsNothing);
      expect(
          find.text('This job cannot be held: it is already on its way to the printer.'),
          findsOneWidget,
          reason: 'a control that vanishes looks like a bug; a line that says why is information');
    } finally {
      b.dispose();
    }
  });

  testWidgets('a waiting job is offered the hold, with no explanation line',
      (WidgetTester tester) async {
    final b = await mount(tester, 'queued');
    try {
      expect(find.byType(HoldUntilSection), findsOneWidget);
      expect(
          find.text('This job cannot be held: it is already on its way to the printer.'),
          findsNothing);
    } finally {
      b.dispose();
    }
  });
}
