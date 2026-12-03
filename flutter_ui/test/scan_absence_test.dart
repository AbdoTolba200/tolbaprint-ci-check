import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// Absence contract on the scan path: a scan request carries no paper size or
/// colour mode when the scanner never advertised one. A default the scanner did
/// not report is the app making a claim on its behalf.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> previewPayload() => {
        'hasSource': false,
        'previewKind': '',
        'fileName': '',
        'mimeType': '',
        'sizeBytes': 0,
        'pageSelectionSupported': false,
        'totalPages': 0,
        'selectedPages': const <int>[],
        'pageRange': 'All',
        'canSubmit': false,
        'previewAvailable': false,
        'userMessage': '',
        'technicalMessage': '',
      };

  Future<TolbaBridge> bootstrapped(List<Map<String, dynamic>> calls) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const <Map<String, dynamic>>[],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'scanOnePage') {
        calls.add({
          for (final e in (call.arguments as Map).entries) '${e.key}': e.value,
        });
        return {'available': true, 'ok': true};
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  test('a scan with no advertised options sends no paperSize and no colorMode',
      () async {
    final calls = <Map<String, dynamic>>[];
    final bridge = await bootstrapped(calls);

    await bridge.scanOnePage('p1');

    expect(calls, hasLength(1));
    expect(
      calls.single.containsKey('paperSize'),
      isFalse,
      reason: 'an absent key writes no scan media attribute',
    );
    expect(
      calls.single.containsKey('colorMode'),
      isFalse,
      reason: 'an absent key writes no scan colour attribute',
    );
    expect(calls.single['resolutionDpi'], 300);

    bridge.dispose();
  });

  test('an advertised option is still sent', () async {
    final calls = <Map<String, dynamic>>[];
    final bridge = await bootstrapped(calls);

    await bridge.scanOnePage('p1', paperSize: 'LETTER', colorMode: 'RGB24');

    expect(calls.single['paperSize'], 'LETTER');
    expect(calls.single['colorMode'], 'RGB24');

    bridge.dispose();
  });
}
