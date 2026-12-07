import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// The bridge's own copy of the settings has to agree with the host. A save the
/// host refuses, or never answers, must leave that copy on the old value: the
/// switch on screen already rolls back, and a copy that kept the new value made
/// the refused setting come back the next time Settings was opened.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  var fail = true;

  setUp(() {
    fail = true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'saveAppSettings') return null;
      if (fail) {
        throw PlatformException(code: 'SAVE_FAILED', message: 'host refused');
      }
      return {'suggestionsEnabled': false};
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('a refused save leaves the bridge on the old value', () async {
    final bridge = TolbaBridge();
    expect(bridge.settings.suggestionsEnabled, isNull,
        reason: 'nothing has reported it yet');
    await bridge.saveAppSettings({'suggestionsEnabled': false});
    expect(bridge.settings.suggestionsEnabled, isNull,
        reason: 'the host refused, and nothing has reported it yet: the bridge must not claim a value');
  });

  test('a host that answers nothing leaves the bridge on the old value',
      () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
    final bridge = TolbaBridge();
    await bridge.saveAppSettings({'suggestionsEnabled': false});
    expect(bridge.settings.suggestionsEnabled, isNull,
        reason: 'no answer is not a confirmation, and nothing has reported it yet');
  });

  test('a confirmed save is taken from the host answer', () async {
    fail = false;
    final bridge = TolbaBridge();
    await bridge.saveAppSettings({'suggestionsEnabled': false});
    expect(bridge.settings.suggestionsEnabled, isFalse);
  });
}
