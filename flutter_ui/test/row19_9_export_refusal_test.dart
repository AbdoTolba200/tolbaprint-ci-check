import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

// Row 19.9, the DART HALF only. This proves what TolbaBridge.exportData does on the Dart side, with
// the method channel stubbed. It says nothing about whether the Kotlin host refuses the same cases
// the same way, and it must not be read as proof that it does.
//
//  - An unknown kind is refused inside exportData (tolba_bridge.dart:3542-3545) and the host is
//    never asked.
//  - A host refusal arrives as a PlatformException, which _invokeOp turns into an error with no
//    payload. exportData passes it on as a refusal (tolba_bridge.dart:3556-3562) with the host's own
//    code and message, an empty path and ok false. Without that branch the empty payload goes through
//    FileTransferResult.fromMap and the refusal's code is lost.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  test('an unknown kind is refused by the Dart side and the host is never called', () async {
    final exportCalls = <Object?>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'exportData') exportCalls.add(call.arguments);
      return null;
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);

    final result = await bridge.exportData('nonsense');

    expect(result.ok, isFalse);
    expect(result.error, 'UNSUPPORTED_KIND');
    expect(result.available, isTrue);
    expect(result.path, '');
    expect(exportCalls, isEmpty,
        reason: 'the kind guard must answer before the channel is used');
  });

  test('control: a known kind does reach the host', () async {
    final exportCalls = <Object?>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'exportData') {
        exportCalls.add((call.arguments as Map)['kind']);
        return {'ok': true, 'path': '/exports/jobs.csv'};
      }
      return null;
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);

    final result = await bridge.exportData('jobsCsv');

    expect(exportCalls, ['jobsCsv']);
    expect(result.ok, isTrue);
    expect(result.path, '/exports/jobs.csv');
  });

  test('a host refusal is passed through as a refusal with its own code and no path', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'exportData') {
        throw PlatformException(code: 'EXPORT_REFUSED_SECRET', message: 'secret key found');
      }
      return null;
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);

    final result = await bridge.exportData('backup');

    expect(result.ok, isFalse);
    expect(result.available, isTrue);
    expect(result.error, 'EXPORT_REFUSED_SECRET');
    expect(result.message, 'secret key found');
    expect(result.path, '');
  });
}
