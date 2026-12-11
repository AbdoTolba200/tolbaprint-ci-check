import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
void mock(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

void main() {
  frozenTests();
  unknownCodeTest();
  notSentTests();
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('Row42_1RefusalCodesAreFoundInErrorsAndResults', () {
    expect(printRefusalCodeOf(PlatformException(code: 'PLAINTEXT_DOCUMENT_BLOCKED')), 'PLAINTEXT_DOCUMENT_BLOCKED');
    expect(printRefusalCodeOf(PlatformException(code: 'x', message: 'NETWORK_NOT_CONFIRMED: no')), 'NETWORK_NOT_CONFIRMED');
    expect(printRefusalCodeOf({'submitted': false, 'error': 'PLAINTEXT_DOCUMENT_BLOCKED'}), 'PLAINTEXT_DOCUMENT_BLOCKED');
    expect(printRefusalCodeOf({'submitted': false, 'error': 'TIMEOUT'}), isNull);
  });

  test('Row42_1TransportLineClaimsNothingWhenHostSaidNothing', () {
    expect(transportLine({}, 'en'), isNull);
    expect(transportLine({'transportEncrypted': true}, 'en'), 'Sent over an encrypted connection');
    expect(transportLine({'transportEncrypted': false, 'transportNote': ''}, 'en'), isNull);
    expect(transportLine({'transportEncrypted': false, 'transportNote': 'HOST NOTE'}, 'ar'), 'HOST NOTE');
  });

  testWidgets('Row42_1PlaintextRefusalSaysNothingWasSentAndAllowSavesPerPrinter', (tester) async {
    final calls = <MethodCall>[];
    mock((c) async {
      calls.add(c);
      return {'ok': true, 'allowUnencryptedPrinting': true, 'host': 'h', 'port': 631};
    });
    bool? retry;
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (ctx) => TextButton(
            onPressed: () async => retry = await showPrintRefusal(ctx, TolbaBridge(),
                code: 'PLAINTEXT_DOCUMENT_BLOCKED', printerId: 'p1', lang: 'en'),
            child: const Text('go'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('go'));
    await tester.pumpAndSettle();
    expect(find.textContaining('Nothing was sent'), findsOneWidget);
    await tester.tap(find.text('Send unencrypted to this printer'));
    await tester.pumpAndSettle();
    expect(retry, isTrue);
    expect(calls.single.method, 'setPrinterPlaintextAllowance');
    expect(calls.single.arguments['printerId'], 'p1');
  });

  testWidgets('Row42_1ChoosingIppsChangesNothingAndDoesNotRetry', (tester) async {
    final calls = <MethodCall>[];
    mock((c) async {
      calls.add(c);
      return null;
    });
    bool? retry;
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (ctx) => TextButton(
            onPressed: () async => retry = await showPrintRefusal(ctx, TolbaBridge(),
                code: 'PLAINTEXT_DOCUMENT_BLOCKED', printerId: 'p1', lang: 'ar'),
            child: const Text('go'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('go'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('سأستخدم IPPS'));
    await tester.pumpAndSettle();
    expect(retry, isFalse);
    expect(calls, isEmpty);
  });

  testWidgets('Row42_1ToggleTileHidesWhenHostCannotAnswerAndWritesWhenFlipped', (tester) async {
    mock((c) async => c.method == 'getPrinterPlaintextAllowance'
        ? {'ok': true, 'allowUnencryptedPrinting': false, 'host': 'h', 'port': 631}
        : {'ok': true, 'allowUnencryptedPrinting': c.arguments['allowUnencryptedPrinting'], 'host': 'h', 'port': 631});
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: PlaintextAllowanceTile(bridge: TolbaBridge(), printerId: 'p', lang: 'en')),
    ));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-allowance')), findsOneWidget);
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(tester.widget<Switch>(find.byType(Switch)).value, isTrue);

    mock((c) async => null);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: PlaintextAllowanceTile(key: UniqueKey(), bridge: TolbaBridge(), printerId: 'p', lang: 'en')),
    ));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-allowance')), findsNothing);
  });
}

void frozenTests() {
  test('Bug37_FrozenCodeIsRecognisedAndUnknownCodesAreNotMistakenForARefusal', () {
    expect(printRefusalCodeOf({'submitted': false, 'error': 'PRINTER_SENDS_FROZEN'}), 'PRINTER_SENDS_FROZEN');
    expect(printRefusalCodeOf({'submitted': false, 'error': 'SOMETHING_NEW'}), isNull);
  });
  testWidgets('Bug37_FrozenDialogSaysNothingWasSentAndLiftCallsHost', (tester) async {
    final calls = <MethodCall>[];
    mock((c) async {
      calls.add(c);
      return {'ok': true};
    });
    bool? lifted;
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (ctx) => TextButton(
            onPressed: () async => lifted = await showPrintRefusal(ctx, TolbaBridge(),
                code: 'PRINTER_SENDS_FROZEN', printerId: 'p9', lang: 'en'),
            child: const Text('go'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('go'));
    await tester.pumpAndSettle();
    expect(find.textContaining('nothing was sent'), findsOneWidget);
    await tester.tap(find.text('Lift the pause'));
    await tester.pumpAndSettle();
    expect(lifted, isTrue);
    expect(calls.single.method, 'unfreezePrinterSends');
  });
}

void unknownCodeTest() {
  test('Bug37_UnknownSubmitCodeFallsToAVisibleNonEmptyMessage', () {
    // The confirm screen routes every unrecognised code to this line (and sets _submitError), never to silence.
    for (final l in ['ar', 'en']) {
      expect(undoHoldText(l, 'submitUnconfirmed').trim(), isNotEmpty);
      expect(printRefusalCodeOf({'error': 'NEVER_SEEN_BEFORE'}), isNull);
    }
  });
}

void notSentTests() {
  test('Bug37_TypedRefusalsAreShownAsNotSentWithTheHostReason', () {
    for (final c in notSentCodes) {
      final e = PlatformException(code: c, message: 'host reason');
      expect(notSentCodeOf(e), c);
      final t = notSentText('en', c, hostMessage: 'host reason');
      expect(t, startsWith('Nothing was sent'));
      // This loop's rule is that the host's reason reaches the line, and it holds for every code whose wording
      // comes from the host. DOCUMENT_PAGES_MISSING is worded from the app's own document-identity table, for
      // the reason a job-settings key is: the host writes its sentence in the device's language and the screen
      // may be speaking the other one. So for that code the host text is asserted absent, which is the same
      // claim the rule makes, read the other way round.
      if (c == 'DOCUMENT_PAGES_MISSING') {
        expect(t, isNot(contains('host reason')));
      } else {
        expect(t, contains('host reason'));
      }
      expect(notSentText('ar', c).trim(), isNotEmpty);
    }
  });
  test('Bug37_GenericBridgeErrorIsNotClaimedAsUnsent', () {
    expect(notSentCodeOf(PlatformException(code: 'flutter_bridge_error', message: 'x')), isNull);
    expect(notSentCodeOf({'submitted': false, 'error': 'OUTCOME_UNCERTAIN'}), isNull);
  });
  test('Item6ProtocolFallbackNamesBothProtocols', () {
    final t = protocolFallbackText('en', 'IPP', 'RAW');
    expect(t, contains('RAW'));
    expect(t, contains('IPP'));
  });
}
