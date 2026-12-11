import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/network_trust.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/network_trust_gate.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void mock(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

Future<bool?> run(WidgetTester tester, TolbaBridge b, {String lang = 'en', Future<void> Function()? during}) async {
  bool? result;
  await tester.pumpWidget(MaterialApp(
    home: Scaffold(
      body: Builder(
        builder: (ctx) => TextButton(
          onPressed: () async => result = await ensureNetworkTrusted(ctx, b, lang),
          child: const Text('go'),
        ),
      ),
    ),
  ));
  await tester.tap(find.text('go'));
  await tester.pumpAndSettle();
  if (during != null) await during();
  await tester.pumpAndSettle();
  return result;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('Row42_3DecisionCodesMapAndAnythingElseIsUnavailableNotAllow', () {
    expect(networkTrustDecisionFrom('ALLOW'), NetworkTrustDecision.allow);
    expect(networkTrustDecisionFrom('ASK_USER'), NetworkTrustDecision.askUser);
    expect(networkTrustDecisionFrom('BLOCK_PUBLIC'), NetworkTrustDecision.blockPublic);
    expect(networkTrustDecisionFrom('weird'), NetworkTrustDecision.unavailable);
  });

  testWidgets('Row42_3AskUserShowsDialogAndConfirmCallsHostThenAllowsScan', (tester) async {
    final calls = <String>[];
    mock((c) async {
      calls.add(c.method);
      if (c.method == 'getNetworkTrust') {
        return {'decision': 'ASK_USER', 'networkId': 'net-1', 'scanNoticeKey': 'SCAN_NOTICE', 'scanMaxHosts': 254};
      }
      if (c.method == 'confirmTrustedNetwork') {
        expect(c.arguments['networkId'], 'net-1');
        return {'ok': true};
      }
      return null;
    });
    final r = await run(tester, TolbaBridge(), during: () async {
      expect(find.text('Do you trust this network?'), findsOneWidget);
      // 51.57: the host sends a key and this screen words it. What shows before the scan is the app's own
      // sentence, in the language on screen, carrying the engine's cap - not a sentence the host wrote.
      expect(find.textContaining('up to 254 addresses'), findsOneWidget);
      expect(find.textContaining('Nothing is sent to the internet'), findsOneWidget);
      await tester.tap(find.text('I trust this network'));
    });
    expect(r, isTrue);
    expect(calls, ['getNetworkTrust', 'confirmTrustedNetwork', 'acknowledgeScanNotice']);
  });

  testWidgets('Row42_3DecliningNeverConfirmsAndNeverScans', (tester) async {
    final calls = <String>[];
    mock((c) async {
      calls.add(c.method);
      return {'decision': 'ASK_USER', 'networkId': 'net-1'};
    });
    final r = await run(tester, TolbaBridge(), during: () async => tester.tap(find.text('Not now')));
    expect(r, isFalse);
    expect(calls, ['getNetworkTrust']);
  });

  testWidgets('Row42_3ConfirmFailureDoesNotStartScan', (tester) async {
    mock((c) async => c.method == 'getNetworkTrust'
        ? {'decision': 'ASK_USER', 'networkId': 'n'}
        : {'ok': false});
    final r = await run(tester, TolbaBridge(), during: () async => tester.tap(find.text('I trust this network')));
    expect(r, isFalse);
  });

  testWidgets('Row42_3BlockPublicExplainsWhyAndDoesNotScan', (tester) async {
    mock((c) async => {'decision': 'BLOCK_PUBLIC', 'networkId': 'n'});
    final r = await run(tester, TolbaBridge());
    expect(r, isFalse);
    expect(find.textContaining('public network'), findsOneWidget);
  });

  testWidgets('Row42_3AllowAndMissingHostMethodDoNotBlock', (tester) async {
    // 42.4 changed what ALLOW means: the host refuses a sweep until its notice has been shown and
    // acknowledged, so an ALLOW that arrives with a notice starts the scan once the user continues.
    // The blank-notice case is Row42_4ABlankNoticeBlocksTheScanInsteadOfStartingOneIntoARefusal, and it blocks.
    mock((c) async => {'decision': 'ALLOW', 'networkId': 'n', 'scanNoticeKey': 'SCAN_NOTICE', 'scanMaxHosts': 254});
    expect(
      await run(tester, TolbaBridge(), during: () async => tester.tap(find.text('Understood, start the search'))),
      isTrue,
    );
    // A host that does not answer at all does not block here: the host enforces its own rule and
    // the sweep's refusal comes back to the UI as its own sentence (see the scan_policy backstop).
    mock((c) async => throw MissingPluginException());
    expect(await run(tester, TolbaBridge()), isTrue);
  });

  test('Row42_1PlaintextAllowanceRoundTripsThroughBridgeJson', () async {
    mock((c) async {
      if (c.method == 'setPrinterPlaintextAllowance') {
        expect(c.arguments['allowUnencryptedPrinting'], true);
        return {'ok': true, 'allowUnencryptedPrinting': true, 'host': '10.0.0.2', 'port': 631};
      }
      return {'ok': true, 'allowUnencryptedPrinting': false, 'host': '10.0.0.2', 'port': 631};
    });
    final b = TolbaBridge();
    expect((await b.getPrinterPlaintextAllowance('p')).allowed, isFalse);
    final set = await b.setPrinterPlaintextAllowance('p', true);
    expect(set.allowed, isTrue);
    expect(set.port, 631);
    expect((await b.getPrinterPlaintextAllowance('')).ok, isFalse);
  });

  testWidgets('Row42_4ABlankNoticeBlocksTheScanInsteadOfStartingOneIntoARefusal', (tester) async {
    // 42.4: the engine refuses a sweep without the notice acknowledged. A blank notice therefore
    // means "we could not obtain it", and the scan must not start - otherwise the user sees an
    // empty network instead of a failure.
    final calls = <String>[];
    mock((c) async {
      calls.add(c.method);
      return {'decision': 'ALLOW', 'networkId': 'net-1', 'scanNoticeKey': '', 'scanMaxHosts': 254};
    });
    final r = await run(tester, TolbaBridge());
    expect(r, isFalse);
    expect(calls, ['getNetworkTrust'], reason: 'nothing may scan or claim an acknowledgement');
  });
}
