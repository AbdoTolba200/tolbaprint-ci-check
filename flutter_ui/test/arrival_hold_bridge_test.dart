import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';

/// Row 50.32: the bridge surface a held job needs. The host reports the signals
/// it sees, the app decides, and the app claims the send - so these tests pin
/// the exact method names and arguments the host implements against
/// (FlutterUiBridgeContract.METHOD_HOLD_JOB_UNTIL_CONDITION and the constants
/// beside it), and that nothing is ever held on a guess.
void main() {
  // Harness init only: the mock messenger below is read before any test runs.
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  void answer(Object? result) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return result;
    });
  }

  setUp(calls.clear);
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('the hold carries the stated condition and the timeout', () async {
    answer({'holdId': 'h1', 'state': 'waiting'});
    final id = await TolbaBridge().holdJobUntilCondition(
        jobId: 'j1',
        condition: HoldCondition.network('شبكة المكتب الرئيسية'));
    expect(id, 'h1');
    expect(calls.single.method, 'holdJobUntilCondition');
    expect(calls.single.arguments, {
      'jobId': 'j1',
      'holdKind': 'network',
      'holdValue': 'شبكة المكتب الرئيسية',
      'holdTimeoutMinutes': 120,
    });
  });

  test('a time condition sends its instant and no value', () async {
    answer({'holdId': 'h2'});
    await TolbaBridge().holdJobUntilCondition(
        jobId: 'j1',
        condition: HoldCondition.time(DateTime.utc(2026, 12, 7, 9, 30)),
        timeout: const Duration(minutes: 45));
    final args = calls.single.arguments as Map;
    expect(args['holdKind'], 'time');
    expect(args['holdAt'], '2026-12-07T09:30:00.000Z');
    expect(args.containsKey('holdValue'), isFalse);
    expect(args['holdTimeoutMinutes'], 45);
  });

  test('a condition with no value never reaches the host', () async {
    answer({'holdId': 'h3'});
    final id = await TolbaBridge().holdJobUntilCondition(
        jobId: 'j1', condition: HoldCondition.network('   '));
    expect(id, isNull);
    expect(calls, isEmpty, reason: 'no condition, no hold: nothing is guessed');
  });

  test('a host that took no hold gives null, not a made-up id', () async {
    answer({'ok': true});
    final bridge = TolbaBridge();
    expect(
        await bridge.holdJobUntilCondition(
            jobId: 'j1', condition: HoldCondition.place('المكتب')),
        isNull);
    // No id, no hold to drive: a hold the host did not take is never recorded on this side either,
    // or a signal for an id the host never issued would be matched against a hold nobody took.
    expect(bridge.arrivalHoldOn('j1'), isNull);
  });

  test('release and cancel carry the hold id and report only what the host did',
      () async {
    answer({'ok': true});
    final bridge = TolbaBridge();
    // holdMode is required, so a release cannot be written without saying which kind it is: the host
    // refuses a release that does not, and this signature makes that a compile error rather than a
    // refusal at runtime.
    expect(
        await bridge.releaseHeldPrintJob('h1', holdMode: 'condition_met'), isTrue);
    expect(calls.last.method, 'releaseHeldJob');
    expect(calls.last.arguments,
        {'holdId': 'h1', 'holdMode': 'condition_met'});
    expect(await bridge.cancelHeldPrintJob('h1'), isTrue);
    expect(calls.last.method, 'cancelHeldJob');
    expect(calls.last.arguments, {'holdId': 'h1'});
    answer({'ok': false});
    expect(await bridge.releaseHeldPrintJob('h1', holdMode: 'send_now'),
        isFalse,
        reason: 'a refused release is not a send');
  });

  test('an unanswered host holds nothing', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
    expect(
        await TolbaBridge().holdJobUntilCondition(
            jobId: 'j1', condition: HoldCondition.network('x')),
        isNull);
  });
}
