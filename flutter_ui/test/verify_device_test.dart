import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// Rows 51.15/51.23: the verify action must say "verified" only when something answered as a
/// printer. `ok` on the reply only means the check ran; `proven` is what counts.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
  });

  void reply(Map<String, dynamic>? payload) {
    messenger.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'verifyDevice');
      expect(call.arguments['printerId'], 'p1');
      return payload;
    });
  }

  test('a proven answer is verified', () async {
    reply({'ok': true, 'answered': true, 'proven': true});
    expect(await TolbaBridge().verifyDevice('p1'), isTrue);
  });

  test('a check that ran but proved nothing is not verified', () async {
    reply({'ok': true, 'answered': false, 'proven': false});
    expect(await TolbaBridge().verifyDevice('p1'), isFalse);
  });

  test('something answered but not as a printer is not verified', () async {
    reply({'ok': true, 'answered': true, 'proven': false});
    expect(await TolbaBridge().verifyDevice('p1'), isFalse);
  });

  test('a refused check is not verified', () async {
    reply({'ok': false, 'error': 'NO_OPEN_PRINT_PORT'});
    expect(await TolbaBridge().verifyDevice('p1'), isFalse);
  });

  test('a reply missing proven is not verified', () async {
    reply({'ok': true});
    expect(await TolbaBridge().verifyDevice('p1'), isFalse);
  });

  test('a host that returns nothing is unavailable, not failed', () async {
    reply(null);
    expect(await TolbaBridge().verifyDevice('p1'), isNull);
  });

  test('a host without the method is unavailable', () async {
    // No mock handler: the channel throws MissingPluginException.
    expect(await TolbaBridge().verifyDevice('p1'), isNull);
  });

  test('an empty printer id never reaches the host', () async {
    var called = false;
    messenger.setMockMethodCallHandler(channel, (call) async {
      called = true;
      return {'ok': true, 'proven': true};
    });
    expect(await TolbaBridge().verifyDevice(''), isNull);
    expect(called, isFalse);
  });
}
