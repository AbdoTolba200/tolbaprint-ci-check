import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// The host sends a messageKey (idle_no_printers, idle_has_printers, connected, scan_done, scan_failed + detail);
/// the screen shows the localized line for it. Unknown or absent key: no localized line, nothing guessed.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
  final arabic = RegExp(r'[\u0600-\u06FF]');

  Future<TolbaBridge> pump(WidgetTester t, String lang, Map<String, Object?> discovery) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}, 'discovery': discovery};
      return null;
    });
    t.view.physicalSize = const Size(400, 900);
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
    return b;
  }

  Future<void> done(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  String allText(WidgetTester t) => t.widgetList<Text>(find.byType(Text)).map((w) => w.data ?? w.textSpan?.toPlainText() ?? '').join('\n');

  final cases = <String, (String Function(AppLocalizations), String)>{
    'idle_no_printers': ((l) => l.discMsgIdleNoPrinters, 'idle'),
    'idle_has_printers': ((l) => l.discMsgIdleHasPrinters, 'connected'),
    'connected': ((l) => l.discMsgConnected, 'connected'),
    'scan_done': ((l) => l.discMsgScanDone, 'connected'),
  };
  for (final lang in ['en', 'ar']) {
    for (final e in cases.entries) {
      testWidgets('MessageKey_${e.key}_ShowsTheLocalizedLine_$lang', (t) async {
        // The host also sends prose in `message` in the other language: it must not win over the key.
        final b = await pump(t, lang, {'phase': e.value.$2, 'messageKey': e.key, 'message': 'host prose that must not show'});
        final l10n = await AppLocalizations.delegate.load(Locale(lang));
        final line = e.value.$1(l10n);
        expect(find.text(line), findsOneWidget);
        expect(allText(t), isNot(contains('host prose that must not show')));
        if (lang == 'en') expect(arabic.hasMatch(allText(t)), isFalse);
        expect(t.takeException(), isNull);
        await done(t, b);
      });
    }
    testWidgets('MessageKey_scan_failed_ShowsTheLineOnly_AndTheHostTextGoesToTheTimeline_$lang', (t) async {
      final b = await pump(t, lang, {'phase': 'failed', 'messageKey': 'scan_failed', 'messageDetail': 'SocketException: boom'});
      final l10n = await AppLocalizations.delegate.load(Locale(lang));
      // The banner is the localized sentence, whole and alone: the host's exception is not copy.
      final banner = t.widgetList<InlineBanner>(find.byType(InlineBanner)).firstWhere((w) => w.variant == InlineBannerVariant.critical);
      expect(banner.message, l10n.discMsgScanFailed);
      expect(banner.message, isNot(contains('SocketException')));
      expect(find.text(isolateBidiRuns('${l10n.discMsgScanFailed} SocketException: boom')), findsNothing);
      // The raw text is not deleted: it is in the diagnostics timeline card, one item. The card sits
      // below the stages in a lazily built ListView, so in a language whose sentences are longer it
      // is not built until it is scrolled to - which is why this only failed in English.
      await t.dragUntilVisible(
        find.textContaining('SocketException: boom'),
        find.byType(ListView).first,
        const Offset(0, -200),
      );
      expect(find.textContaining('SocketException: boom'), findsOneWidget);
      expect(t.takeException(), isNull);
      await done(t, b);
    });
    testWidgets('UnknownOrAbsentMessageKey_ShowsNoLocalizedLine_$lang', (t) async {
      final b = await pump(t, lang, {'phase': 'idle', 'messageKey': 'something_new'});
      final l10n = await AppLocalizations.delegate.load(Locale(lang));
      for (final s in [l10n.discMsgIdleNoPrinters, l10n.discMsgIdleHasPrinters, l10n.discMsgConnected, l10n.discMsgScanDone, l10n.discMsgScanFailed, l10n.discMsgDisconnected]) {
        expect(find.text(s), findsNothing);
      }
      expect(find.byKey(const ValueKey('disc-host-message')), findsNothing);
      await done(t, b);
    });
  }

  testWidgets('NoArabicInEnglishForEveryKeyOnTheScreen', (t) async {
    for (final k in ['idle_no_printers', 'idle_has_printers', 'connected', 'scan_done', 'scan_failed']) {
      final b = await pump(t, 'en', {'phase': 'idle', 'messageKey': k, 'message': 'رسالة عربية', 'messageDetail': k == 'scan_failed' ? 'boom' : null});
      expect(arabic.hasMatch(allText(t)), isFalse, reason: k);
      await done(t, b);
    }
  });

  testWidgets('ClientStates_HaveNoArabicProseInTheBridge', (t) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async => null);
    final b = TolbaBridge();
    expect(b.discovery.message, isEmpty); // start-up state
    await b.startDiscovery();
    expect(b.discovery.message, isEmpty); // scan requested
    expect(arabic.hasMatch(b.discovery.message), isFalse);
    b.dispose();
  });

  test('FromMap_ReadsKeyAndDetail_EmptyBecomesNull', () {
    final p = DiscoveryProgressVm.fromMap({'phase': 'connected', 'messageKey': 'scan_failed', 'messageDetail': 'x'});
    expect(p.messageKey, 'scan_failed');
    expect(p.messageDetail, 'x');
    final q = DiscoveryProgressVm.fromMap({'phase': 'idle', 'messageKey': '  ', 'message': 'm'});
    expect(q.messageKey, isNull);
    expect(q.messageDetail, isNull);
    expect(q.message, 'm');
  });
}
