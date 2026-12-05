import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// Row 50.45: the printer the user picked crosses the bridge as one optional argument, and a request
/// he did not narrow is byte-for-byte the request it was before.
///
/// The host is mocked at the platform channel, the same way bridge_v2_test.dart does it, so what runs
/// is the real TolbaBridge building the real argument map.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      // The host's own "no plan" answer: the bridge must pass it through, not turn it into null.
      return <String, Object?>{
        'ok': false,
        'error': 'NO_RECOVERY_PLAN',
        'evidenceGaps': <Object?>[],
      };
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<dynamic, dynamic> argsOf(MethodCall call) => call.arguments as Map<dynamic, dynamic>;

  test('a request with no pick carries only the key', () async {
    final outcome = await TolbaBridge().getRecoveryPlan('sub-1');
    expect(calls, hasLength(1));
    expect(calls.single.method, 'getRecoveryPlan');
    final args = argsOf(calls.single);
    expect(args['originalKey'], 'sub-1');
    expect(args.containsKey('preferredTargetPrinterId'), isFalse);
    expect(outcome, isNotNull);
    expect(outcome!.ok, isFalse);
  });

  test('the pick crosses as preferredTargetPrinterId', () async {
    await TolbaBridge().getRecoveryPlan('sub-1', preferredTargetPrinterId: 'prn-2');
    final args = argsOf(calls.single);
    expect(args['originalKey'], 'sub-1');
    expect(args['preferredTargetPrinterId'], 'prn-2');
  });

  test('a blank pick is not sent at all', () async {
    await TolbaBridge().getRecoveryPlan('sub-1', preferredTargetPrinterId: '   ');
    expect(argsOf(calls.single).containsKey('preferredTargetPrinterId'), isFalse);
  });

  test('the pick is trimmed before it is sent', () async {
    await TolbaBridge().getRecoveryPlan('sub-1', preferredTargetPrinterId: ' prn-2 ');
    expect(argsOf(calls.single)['preferredTargetPrinterId'], 'prn-2');
  });
}
