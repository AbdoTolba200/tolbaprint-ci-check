import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/network_trust_gate.dart';

/// Row 51.57: text a person reads is resolved in the language the screen is speaking. The engine used to send a
/// finished Arabic sentence and this widget put it on screen as-is, so an English screen read Arabic - and the
/// test that covered it asserted the host's sentence verbatim, so it witnessed the wrong behaviour instead of
/// catching it.
///
/// These tests hold the rule rather than describe it: no Arabic character may reach an English screen, and the
/// number in the notice comes from the host that enforces it.
const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

final _arabic = RegExp(r'[\u0600-\u06FF]');

void mock(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

Future<bool?> run(WidgetTester tester, {required String lang, required Map<String, Object?> trust}) async {
  mock((c) async => c.method == 'getNetworkTrust' ? trust : {'ok': true});
  bool? result;
  await tester.pumpWidget(MaterialApp(
    home: Scaffold(
      body: Builder(
        builder: (ctx) => TextButton(
          onPressed: () async => result = await ensureNetworkTrusted(ctx, TolbaBridge(), lang),
          child: const Text('go'),
        ),
      ),
    ),
  ));
  await tester.tap(find.text('go'));
  await tester.pumpAndSettle();
  return result;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('an English screen words the notice itself, with no Arabic on it', (tester) async {
    await run(tester, lang: 'en', trust: {
      'decision': 'ALLOW',
      'networkId': 'n',
      'scanNoticeKey': 'SCAN_NOTICE',
      'scanMaxHosts': 254,
    });
    final shown = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? '').join('\n');
    expect(shown.contains('up to 254 addresses'), isTrue, reason: shown);
    expect(shown.contains('Nothing is sent to the internet'), isTrue, reason: shown);
    expect(_arabic.hasMatch(shown), isFalse, reason: 'an English screen showed Arabic: $shown');
  });

  testWidgets('an Arabic screen words the same key in Arabic, and never shows the key', (tester) async {
    await run(tester, lang: 'ar', trust: {
      'decision': 'ALLOW',
      'networkId': 'n',
      'scanNoticeKey': 'SCAN_NOTICE',
      'scanMaxHosts': 254,
    });
    final shown = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? '').join('\n');
    expect(shown.contains('254'), isTrue, reason: shown);
    expect(_arabic.hasMatch(shown), isTrue, reason: 'an Arabic screen showed no Arabic: $shown');
    expect(shown.contains('SCAN_NOTICE'), isFalse, reason: 'the key itself reached the screen: $shown');
  });

  test('the number in the sentence is the host cap, in both languages', () {
    for (final lang in const ['ar', 'en']) {
      for (final cap in const [254, 128]) {
        final text = trustNoticeText(lang, 'SCAN_NOTICE', cap)!;
        expect(text.contains('$cap'), isTrue, reason: '$lang sentence ignored the cap $cap: $text');
        // And it is not a sentence with a number written into it: the other cap is absent.
        for (final other in const [254, 128]) {
          if (other == cap) continue;
          expect(text.contains('$other'), isFalse, reason: '$lang sentence carries a fixed number: $text');
        }
      }
    }
  });

  testWidgets('a host sentence in the notice field is not shown: only a key is', (tester) async {
    // The old host shape, kept as a case so a regression cannot come back quietly: a finished sentence in the
    // notice field is not a key this build knows, so the scan blocks and the screen says so in its own words.
    final result = await run(tester, lang: 'en', trust: {
      'decision': 'ALLOW',
      'networkId': 'n',
      'scanNotice': 'سيفحص التطبيق الأجهزة على شبكتك المحلية',
      'scanMaxHosts': 254,
    });
    expect(result, isFalse, reason: 'a scan started without a notice this build can word');
    final shown = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? '').join('\n');
    expect(_arabic.hasMatch(shown), isFalse, reason: 'the host sentence reached an English screen: $shown');
  });

  test('an unknown key says the build has no words for it, not that nothing arrived', () {
    expect(trustNoticeText('en', 'SOME_FUTURE_NOTICE', 254), isNull);
    expect(trustNoticeText('en', '', 254), isNull);
    expect(trustNoticeText('en', 'SCAN_NOTICE', 0), isNull, reason: 'no cap from the host means no sentence to promise one');
  });
}
