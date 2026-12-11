import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// probeHostAddress contract tests. The Kotlin side adds `probeHostAddress`
/// incrementally, so the Dart side must degrade to a structured result on a
/// missing method (MissingPluginException) instead of crashing.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('parses a successful probe payload', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'probeHostAddress');
      expect(call.arguments['host'], '192.168.1.50');
      expect(call.arguments['port'], 631);
      return <String, dynamic>{
        'reachable': true,
        'classification': 'printer',
        'protocol': 'IPP',
        'confidence': 86,
      };
    });

    final bridge = TolbaBridge();
    final result = await bridge.probeHostAddress('192.168.1.50', 631);
    expect(result.available, isTrue);
    expect(result.reachable, isTrue);
    expect(result.classification, 'printer');
    expect(result.protocol, 'IPP');
    expect(result.confidence, '86%');
    expect(result.hasClassification, isTrue);
  });

  test('a confidence of 1 stays 1%, not 100%', () async {
    // Regression: the bridge used to treat any value <= 1 as a fraction and multiply
    // it by 100, so a probe that reported 1 on the 0-100 scale rendered "100%".
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      return <String, dynamic>{
        'reachable': true,
        'classification': 'printer',
        'protocol': 'IPP',
        'confidence': 1,
      };
    });

    final bridge = TolbaBridge();
    final result = await bridge.probeHostAddress('192.168.1.51', 631);
    expect(result.confidence, '1%');
  });

  test('confidence is rendered as a 0-100 percentage and clamped', () async {
    Future<String> probeWith(Object confidence) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        return <String, dynamic>{
          'reachable': true,
          'classification': 'printer',
          'confidence': confidence,
        };
      });
      final result = await TolbaBridge().probeHostAddress('192.168.1.52', 631);
      return result.confidence;
    }

    expect(await probeWith(0), '0%');
    expect(await probeWith(73), '73%');
    expect(await probeWith(100), '100%');
    expect(await probeWith(140), '100%');
    expect(await probeWith(-5), '0%');
    expect(await probeWith('64'), '64%');
  });

  test('confidenceScore is used when confidence is absent', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      return <String, dynamic>{
        'reachable': true,
        'classification': 'printer',
        'confidenceScore': 42,
      };
    });

    final bridge = TolbaBridge();
    final result = await bridge.probeHostAddress('192.168.1.53', 631);
    expect(result.confidence, '42%');
  });

  test('missing bridge method returns a structured unavailable result', () async {
    // No mock handler registered → MissingPluginException from the messenger.
    final bridge = TolbaBridge();
    final result = await bridge.probeHostAddress('braille.local', null);
    expect(result.available, isFalse);
    // 51.78: the method is not in this build, so nothing was asked. null says that; false would
    // claim the host answered and refused, which is a fact this path never learned.
    expect(result.reachable, isNull);
    expect(result.reasonKey, 'probeUnavailableInBuild');
    expect(result.message, isEmpty);
  });

  test('PlatformException returns a reason key without raw transport text', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      throw PlatformException(code: 'PROBE_TIMEOUT', message: 'no answer');
    });

    final bridge = TolbaBridge();
    final result = await bridge.probeHostAddress('10.0.0.9', 9100);
    expect(result.available, isTrue);
    // 51.78: the call threw before any answer came back, so the reachability is unknown. The row's
    // claim is that this field can say "I could not ask" - a false here was the bug.
    expect(result.reachable, isNull);
    expect(result.classification, isEmpty);
    // A transport error is not host-authored verdict text.
    expect(result.reasonKey, 'probeFailed');
    expect(result.message, isEmpty);
  });

  test('updateLanguageCode normalizes and only accepts supported codes', () async {
    final bridge = TolbaBridge();
    bridge.updateLanguageCode('en');
    expect(bridge.settings.languageCode, 'en');
    // An unrecognised code is not kept as if it were a language: the bridge
    // stores 'system', which follows the device locale (tolba_bridge.dart
    // updateLanguageCode, and app.dart resolves it the same way). This used to
    // expect 'ar'; Arabic is no longer the silent fallback for a code the build
    // cannot render.
    bridge.updateLanguageCode('fr');
    expect(bridge.settings.languageCode, 'system');
    bridge.updateLanguageCode('ar');
    expect(bridge.settings.languageCode, 'ar');
    // A blank value means "no choice yet", the same as 'system'.
    bridge.updateLanguageCode('');
    expect(bridge.settings.languageCode, 'system');
  });
}
