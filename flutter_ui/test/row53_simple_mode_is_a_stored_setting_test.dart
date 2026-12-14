import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// The mode is a setting the host stores, not a constant. AppSettingsVm.fromMap hardcoded
/// `simpleMode: true`, so every launch started simple whatever the person had chosen, and the
/// Advanced card - scaling, fit to page, actual size, protocol, media type - was never built: a
/// capability the printer reported could not be reached on a fresh install.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('a stored simpleMode is read, and an absent one keeps the old default', () {
    expect(AppSettingsVm.fromMap(const {'simpleMode': false}).simpleMode, isFalse);
    expect(AppSettingsVm.fromMap(const {'simpleMode': true}).simpleMode, isTrue);
    // A host that has never stored the key is not a host that chose simple mode, but true stays the
    // default there - the same shape the neighbouring switches use.
    expect(AppSettingsVm.fromMap(const <String, dynamic>{}).simpleMode, isTrue);
    // A stored choice survives a later bootstrap that does not carry the key.
    final stored = AppSettingsVm.fromMap(const {'simpleMode': false});
    expect(AppSettingsVm.fromMap(const <String, dynamic>{}, previous: stored).simpleMode, isFalse);
  });

  test('a bridge bootstrapped with simpleMode:false reports false', () async {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') {
        return {
          'printers': const <dynamic>[],
          'jobs': const <dynamic>[],
          'settings': {'simpleMode': false},
        };
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));
    final b = TolbaBridge();
    await b.bootstrap();
    expect(b.settings.simpleMode, isFalse);
    b.dispose();
  });
}
