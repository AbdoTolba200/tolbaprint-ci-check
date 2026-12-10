import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';

/// 52f: a link download's progress reaches Dart, and a cancel reaches the host.
///
/// The progress event is pushed flat, the way the host sends it - type, token, bytes and total at
/// the top of the map, not wrapped in 'data' like the other events - because a listener that looked
/// under 'data' would hear the event and see nothing. That is the defect this test exists for: the
/// host emitted url_fetch_progress from FlutterFrontendActivity and no Dart case ever read it.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late List<MethodCall> calls;
  late Map<String, dynamic> fetchReply;

  void mockHost() {
    calls = <MethodCall>[];
    fetchReply = const {'ok': true, 'reason': 'DOWNLOADED', 'outputPath': '/cache/scans/links/a.pdf'};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      calls.add(c);
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          return {'hasSeenOnboarding': true};
        case 'fetchUrlForPrint':
          return fetchReply;
        case 'cancelUrlFetch':
          return {'found': true};
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  Future<TolbaBridge> started() async {
    final bridge = TolbaBridge();
    // bootstrap opens the event channel; nothing else in the bridge does.
    await bridge.bootstrap();
    // The rule (test/NOTES_widget_pumping.md): the caller disposes it in its own body, not in a
    // teardown - the binding checks for pending timers before teardowns run.
    return bridge;
  }

  Future<void> push(Map<String, dynamic> event) async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
      _events.name,
      const StandardMethodCodec().encodeSuccessEnvelope(event),
      (_) {},
    );
  }

  test('a progress event lands in Dart, flat as the host sends it', () async {
    mockHost();
    final bridge = await started();
    expect(bridge.urlFetchProgress.value, isNull, reason: 'no download has reported yet');

    await push({'type': 'url_fetch_progress', 'token': 'tok-1', 'bytes': 1024, 'total': 4096});
    expect(bridge.urlFetchProgress.value,
        {'token': 'tok-1', 'bytes': 1024, 'total': 4096});

    // A server that sends no length: total is null, never 0. "0 of 0" would read as a finished
    // download, and a server that says nothing about the length is not that.
    await push({'type': 'url_fetch_progress', 'token': 'tok-1', 'bytes': 2048, 'total': null});
    expect(bridge.urlFetchProgress.value?['bytes'], 2048);
    expect(bridge.urlFetchProgress.value?['total'], isNull);
    bridge.dispose();
  });

  test('the token makes a download cancellable, and a cancel reaches the host', () async {
    mockHost();
    final bridge = await started();

    final done = await bridge.fetchUrlForPrint('https://example.test/a.pdf', token: 'tok-9');
    expect(done['ok'], isTrue);
    final fetchCall = calls.lastWhere((c) => c.method == 'fetchUrlForPrint');
    expect((fetchCall.arguments as Map)['token'], 'tok-9');

    expect(await bridge.cancelUrlFetch('tok-9'), isTrue);
    final cancelCall = calls.lastWhere((c) => c.method == 'cancelUrlFetch');
    expect((cancelCall.arguments as Map)['token'], 'tok-9');
    bridge.dispose();
  });

  test('a fetch with no token sends none - the uncancellable call stays what it was', () async {
    mockHost();
    final bridge = await started();
    await bridge.fetchUrlForPrint('https://example.test/c.pdf');
    final fetchCall = calls.lastWhere((c) => c.method == 'fetchUrlForPrint');
    expect((fetchCall.arguments as Map).containsKey('token'), isFalse,
        reason: 'no token means no progress events and nothing to cancel, which the host reads as '
            'the old behaviour');
    bridge.dispose();
  });

  test('a cancelled download comes back cancelled and has no file to use', () async {
    mockHost();
    final bridge = await started();
    fetchReply = const {'ok': false, 'reason': 'CANCELLED', 'outputPath': ''};
    final done = await bridge.fetchUrlForPrint('https://example.test/big.pdf', token: 'tok-3');
    expect(done['ok'], isFalse);
    expect(done['reason'], 'CANCELLED');
    expect((done['outputPath'] ?? '').toString(), isEmpty,
        reason: 'a cancelled fetch has no output path, so no caller can use it as a print source');
    bridge.dispose();
  });

  test('a cancel the host no longer holds is not reported as a cancel', () async {
    mockHost();
    final bridge = await started();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async {
      calls.add(c);
      if (c.method == 'cancelUrlFetch') return {'found': false};
      if (c.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': const [], 'settings': const {}};
      }
      return null;
    });
    expect(await bridge.cancelUrlFetch('tok-gone'), isFalse,
        reason: 'the download had already finished, so the flag was never set');
    bridge.dispose();
  });
}
