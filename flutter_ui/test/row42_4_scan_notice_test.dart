import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/network_trust_gate.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Spec 42.4: the network scan notice is on screen before discovery starts, and the scan does not start until the
/// user has answered. A notice shown after the scan began would not be a notice, so each test checks the start
/// call count at the moment the notice is on screen.
///
/// Row 51.57 changed what crosses the bridge: the host sends a KEY and this app words it in the language on
/// screen. This file used to assert the host's own sentence - including an English test asserting an English host
/// sentence, which is the shape the row names: a witness for the behaviour instead of against it. The notice text
/// is now read from the app's own table, so these tests cannot drift from it, and the English case asserts that no
/// Arabic and no host sentence reaches the screen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  // 51.57: the app's own words for the notice, read from the table the widget reads, so a change to the sentence
  // cannot leave these tests asserting yesterday's.
  final noticeAr = trustNoticeText('ar', 'SCAN_NOTICE', 254)!;
  final noticeEn = trustNoticeText('en', 'SCAN_NOTICE', 254)!;
  const trustWithNotice = {'decision': 'ALLOW', 'networkId': 'n1', 'scanNoticeKey': 'SCAN_NOTICE', 'scanMaxHosts': 254};

  Future<({TolbaBridge bridge, List<String> calls, AppLocalizations l10n})> pump(
    WidgetTester t, {
    required Map<String, Object?> trust,
    String lang = 'ar',
  }) async {
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c.method);
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}};
      if (c.method == 'getNetworkTrust') return trust;
      return null;
    });
    t.view.physicalSize = const Size(800, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: DiscoveryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pump(const Duration(milliseconds: 400));
    return (bridge: b, calls: calls, l10n: await AppLocalizations.delegate.load(Locale(lang)));
  }

  int starts(List<String> calls) => calls.where((m) => m == 'startDiscovery').length;

  Future<void> done(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  Future<void> tapStart(WidgetTester t, AppLocalizations l10n) async {
    await t.ensureVisible(find.text(l10n.discStartScan));
    await t.tap(find.text(l10n.discStartScan));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
  }

  testWidgets('Row42_4_TheNoticeIsOnScreenBeforeTheScanStartsAndTheScanWaitsForTheUser', (t) async {
    final r = await pump(t, trust: trustWithNotice);
    await tapStart(t, r.l10n);
    // The notice is up, in the app's words for the key the host sent, and nothing has been started.
    expect(find.text(isolateBidiRuns(noticeAr)), findsOneWidget);
    expect(starts(r.calls), 0, reason: 'the scan must not have started while the notice is showing');
    expect(r.calls, contains('getNetworkTrust'));
    // Only the user's answer starts it.
    await t.tap(find.byKey(const ValueKey('scan-notice-continue')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.text(isolateBidiRuns(noticeAr)), findsNothing);
    expect(starts(r.calls), 1);
    expect(t.takeException(), isNull);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_CancellingTheNoticeNeverStartsTheScan', (t) async {
    final r = await pump(t, trust: trustWithNotice);
    await tapStart(t, r.l10n);
    expect(find.text(isolateBidiRuns(noticeAr)), findsOneWidget);
    await t.tap(find.text('ليس الآن'));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.text(isolateBidiRuns(noticeAr)), findsNothing);
    expect(starts(r.calls), 0);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_TheNoticeShowsInEnglishToo_AndStillWaits', (t) async {
    // 51.57: the host sentence that used to be asserted here is gone from the contract. The English screen shows
    // the app's own English sentence, and it must not show the Arabic one.
    final r = await pump(t, lang: 'en', trust: trustWithNotice);
    await tapStart(t, r.l10n);
    expect(find.text(isolateBidiRuns(noticeEn)), findsOneWidget);
    expect(find.text(isolateBidiRuns(noticeAr)), findsNothing, reason: 'Arabic reached an English screen');
    expect(find.textContaining('Scans only your local network.'), findsNothing,
        reason: 'a host sentence is not a key, and must not be shown as one');
    expect(find.text('Understood, start the search'), findsOneWidget);
    expect(starts(r.calls), 0);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_AskUserDecisionStillShowsTheNoticeInsideTheTrustQuestion_AndWaits', (t) async {
    final r = await pump(t, trust: {'decision': 'ASK_USER', 'networkId': 'n1', 'scanNoticeKey': 'SCAN_NOTICE', 'scanMaxHosts': 254});
    await tapStart(t, r.l10n);
    expect(find.text(isolateBidiRuns(noticeAr)), findsOneWidget);
    expect(starts(r.calls), 0);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_AnOlderHostWithNoAnswerDoesNotBlockTheScan', (t) async {
    final r = await pump(t, trust: const {});
    await tapStart(t, r.l10n);
    expect(find.byType(AlertDialog), findsNothing);
    expect(starts(r.calls), 1);
    await done(t, r.bridge);
  });
}
