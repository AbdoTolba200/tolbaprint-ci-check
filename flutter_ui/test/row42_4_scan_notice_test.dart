import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Spec 42.4: the network scan notice the host sends (getNetworkTrust.scanNotice) is on screen before
/// discovery starts, and the scan does not start until the user has answered. A notice shown after the
/// scan began would not be a notice, so each test checks the start call count at the moment the notice
/// is on screen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  // Test data standing in for the host's text; the app shows whatever the host sends.
  const notice = 'سيفحص التطبيق عناوين شبكتك المحلية فقط، بحد أقصى 254 جهازًا.';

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
    final r = await pump(t, trust: {'decision': 'ALLOW', 'networkId': 'n1', 'scanNotice': notice});
    await tapStart(t, r.l10n);
    // The notice is up, the host's own words, and nothing has been started.
    expect(find.text(notice), findsOneWidget);
    expect(starts(r.calls), 0, reason: 'the scan must not have started while the notice is showing');
    expect(r.calls, contains('getNetworkTrust'));
    // Only the user's answer starts it.
    await t.tap(find.byKey(const ValueKey('scan-notice-continue')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.text(notice), findsNothing);
    expect(starts(r.calls), 1);
    expect(t.takeException(), isNull);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_CancellingTheNoticeNeverStartsTheScan', (t) async {
    final r = await pump(t, trust: {'decision': 'ALLOW', 'networkId': 'n1', 'scanNotice': notice});
    await tapStart(t, r.l10n);
    expect(find.text(notice), findsOneWidget);
    await t.tap(find.text('ليس الآن'));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.text(notice), findsNothing);
    expect(starts(r.calls), 0);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_TheNoticeShowsInEnglishToo_AndStillWaits', (t) async {
    final r = await pump(t, lang: 'en', trust: {'decision': 'ALLOW', 'networkId': 'n1', 'scanNotice': 'Scans only your local network.'});
    await tapStart(t, r.l10n);
    expect(find.text('Scans only your local network.'), findsOneWidget);
    expect(find.text('Understood, start the search'), findsOneWidget);
    expect(starts(r.calls), 0);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_NoNoticeFromTheHostMeansNoInventedNotice_AndTheScanStarts', (t) async {
    final r = await pump(t, trust: {'decision': 'ALLOW', 'networkId': 'n1', 'scanNotice': ''});
    await tapStart(t, r.l10n);
    expect(find.byType(AlertDialog), findsNothing);
    expect(starts(r.calls), 1);
    await done(t, r.bridge);
  });

  testWidgets('Row42_4_AskUserDecisionStillShowsTheNoticeInsideTheTrustQuestion_AndWaits', (t) async {
    final r = await pump(t, trust: {'decision': 'ASK_USER', 'networkId': 'n1', 'scanNotice': notice});
    await tapStart(t, r.l10n);
    expect(find.text(notice), findsOneWidget);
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
