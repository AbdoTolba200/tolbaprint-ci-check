import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';

/// Spec 16.3: a scanner is listed only when it was really discovered, and the camera is an alternative,
/// never a stand-in for one that did not answer.
///
/// The rule used to be a Kotlin object with no caller, tested on the dead side - a green test that
/// proved nothing about the app. So this file is explicit about what each case drives, because three
/// green tests are not three proofs of wiring:
///
///  1. `the camera is an alternative...` drives the pure rule [scanSources]. It proves the list the
///     screen is allowed to show, and nothing about the screen showing it.
///  2. `a slow printer is dropped at its deadline...` drives [ScanSourceProbe] directly. It proves the
///     deadline and the session cache, and nothing about a widget.
///  3. `the list fills as answers arrive...` drives the REAL screen over the real bridge with a mocked
///     channel. This is the only case that proves the wiring: a saved printer that proves itself
///     becomes a row, one that answers "no" never does, and one that never answers holds nothing up.
///
/// The session cache is process-wide by decision: it is what makes a second visit to the screen cost
/// nothing, and it means two mounted screens in one process share the answers. [setUp] clears it so a
/// test never inherits another test's answers.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const events = MethodChannel('com.mtolba.printerhubpro/events');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  setUp(ScanSourceProbe.forgetSession);
  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMethodCallHandler(events, null);
  });

  test('the camera is an alternative, and never a stand-in for a scanner', () {
    const proved = ScanSourceEntry.network(printerId: 'p1', name: 'Office', protocol: 'eSCL');

    final nothing = scanSources(discovered: const [], cameraAvailable: false);
    expect(nothing, isEmpty, reason: 'no scanner and no camera is an empty list, not an error');

    final cameraOnly = scanSources(discovered: const [], cameraAvailable: true);
    expect(cameraOnly.length, 1);
    expect(cameraOnly.single.isCamera, isTrue);

    final both = scanSources(discovered: const [proved], cameraAvailable: true);
    expect(both.map((source) => source.isCamera), [false, true]);
    expect(both.first.printerId, 'p1');
    expect(both.last.printerId, '', reason: 'the camera carries no printer');
  });

  test('a slow printer is dropped at its deadline, and an answer is kept while a timeout is not', () async {
    final never = Completer<Map<String, dynamic>?>();
    var asked = 0;
    final probe = ScanSourceProbe(
      deadline: const Duration(milliseconds: 50),
      probe: (printerId) async {
        asked++;
        switch (printerId) {
          case 'slow':
            return never.future;
          case 'p1':
            return {'available': true, 'protocol': 'eSCL'};
          default:
            return {'available': false};
        }
      },
    );
    final targets = [
      (printerId: 'p1', name: 'Office'),
      (printerId: 'p2', name: 'Lab'),
      (printerId: 'slow', name: 'Basement'),
    ];

    final first = await probe.probeAll(targets).toList();
    expect(asked, 3, reason: 'every printer is asked once, all at the same time');
    expect(first.map((source) => source.printerId), ['p1'],
        reason: 'only the printer that proved itself is listed');
    expect(probe.known(['p1', 'p2', 'slow']).map((source) => source.printerId), ['p1'],
        reason: 'the answer and the "no" are kept; the timeout is not');

    final second = await probe.probeAll(targets).toList();
    expect(second.map((source) => source.printerId), ['p1']);
    expect(asked, 4, reason: 'p1 and p2 are cached for the session; only the timeout is asked again');
  });

  Future<TolbaBridge> pumpScanCenter(WidgetTester tester, List<MethodCall> calls, Completer<Object?> never) async {
    messenger.setMockMethodCallHandler(events, (call) async {
      if (call.method == 'listen' || call.method == 'cancel') return null;
      throw MissingPluginException('No implementation found for method ${call.method}');
    });
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {'id': 'p1', 'displayName': 'Office', 'vendor': 'HP', 'model': 'L1',
               'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'},
              {'id': 'p2', 'displayName': 'Lab', 'vendor': 'HP', 'model': 'L2',
               'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'},
              {'id': 'p3', 'displayName': 'Basement', 'vendor': 'HP', 'model': 'L3',
               'onlineState': 'ONLINE', 'readinessState': 'READY', 'connectionKind': 'network'},
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getScannerCapabilities':
          final id = (call.arguments as Map)['printerId'];
          if (id == 'p1') return {'available': true, 'protocol': 'eSCL'};
          if (id == 'p2') return {'available': false, 'reason': 'No scanner found'};
          return never.future;
        case 'isDocumentScannerAvailable':
          return false;
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ScanCenterScreen(bridge: bridge, setSection: (_) {}),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    return bridge;
  }

  testWidgets('the list fills as answers arrive, and the slow printer never holds it', (tester) async {
    final calls = <MethodCall>[];
    final never = Completer<Object?>();
    final bridge = await pumpScanCenter(tester, calls, never);

    // p1 answered, p2 answered "no", p3 has not answered yet - and the screen is already usable.
    // This findsOneWidget is what makes the two findsNothing below mean anything: on a screen that
    // listed nothing at all, both would pass. Do not delete it while tidying.
    expect(find.byKey(const ValueKey('scan-source-p1')), findsOneWidget);
    expect(find.byKey(const ValueKey('scan-source-p2')), findsNothing,
        reason: 'a printer that said it cannot scan is never listed');
    expect(find.byKey(const ValueKey('scan-source-p3')), findsNothing,
        reason: 'an unanswered printer is simply not in the list yet');

    // Past the deadline: p3 still must not appear, and nothing hangs on it.
    await tester.pump(scanSourceProbeDeadline + const Duration(seconds: 1));
    expect(find.byKey(const ValueKey('scan-source-p3')), findsNothing);
    expect(find.byKey(const ValueKey('scan-source-p1')), findsOneWidget);

    final probed = calls
        .where((call) => call.method == 'getScannerCapabilities')
        .map((call) => (call.arguments as Map)['printerId'])
        .toSet();
    expect(probed.containsAll(<String>{'p1', 'p2', 'p3'}), isTrue,
        reason: 'every saved printer is probed, not only the selected one');
    bridge.dispose();
  });
}
