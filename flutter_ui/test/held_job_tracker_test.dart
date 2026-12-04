import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// The held-job tracker (spec 50.9): it watches a hold with one 2 s timer, stops
/// when the hold ends or the bridge is disposed, and a hold is never watched
/// twice. flutter_test fails any test that ends with a timer still pending, so
/// "no timer left" is asserted by the test finishing.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  var state = 'HELD';
  var polls = 0;

  setUp(() {
    state = 'HELD';
    polls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getUndoHoldState') {
        polls++;
        return {
          'ok': true,
          'state': state,
          'holdId': 'HOLD_t1',
          'remainingMs': state == 'HELD' ? 20000 : 0,
          'undoPossible': state == 'HELD',
        };
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> settle(WidgetTester t, int seconds) async {
    for (var i = 0; i < seconds * 2; i++) {
      await t.pump(const Duration(milliseconds: 500));
    }
  }

  testWidgets('a hold the engine ended stops the timer by itself', (t) async {
    final b = TolbaBridge();
    b.trackHeldJob('HOLD_t1', 't1');
    await settle(t, 1);
    state = 'DISPATCHED';
    await settle(t, 5);
    final after = polls;
    await settle(t, 6);
    expect(polls, after, reason: 'no poll once the hold is over');
    b.dispose();
  });

  testWidgets('disposing the bridge stops the watch', (t) async {
    final b = TolbaBridge();
    b.trackHeldJob('HOLD_t1', 't1');
    await settle(t, 1);
    b.dispose();
    final after = polls;
    await settle(t, 6);
    expect(polls, after, reason: 'a disposed bridge never polls again');
  });

  testWidgets('a hold is not watched twice', (t) async {
    final b = TolbaBridge();
    b.trackHeldJob('HOLD_t1', 't1');
    b.trackHeldJob('HOLD_t1', 't1');
    await settle(t, 1);
    final base = polls;
    await t.pump(const Duration(seconds: 2));
    await t.pump(const Duration(milliseconds: 50));
    expect(polls - base, 1, reason: 'one tick polls the hold once');
    b.dispose();
  });

  testWidgets('tracking after dispose starts nothing', (t) async {
    final b = TolbaBridge();
    b.dispose();
    b.trackHeldJob('HOLD_t1', 't1');
    await settle(t, 5);
    expect(polls, 0);
  });

  testWidgets('a hold with no hold id or no trace id is not watched', (t) async {
    final b = TolbaBridge();
    b.trackHeldJob('', 't1');
    b.trackHeldJob('HOLD_t1', null);
    await settle(t, 5);
    expect(polls, 0);
    b.dispose();
  });
}
