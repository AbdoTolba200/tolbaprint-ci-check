import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Emulator smoke findings on Advanced discovery at 320 dp: the three count tiles must show their whole label
/// (wrapping, no ellipsis, also at large text), and the English locale must show no Arabic text.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  final arabic = RegExp(r'[\u0600-\u06FF]');

  Future<TolbaBridge> pump(WidgetTester t, String lang, double scale) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {
          'printers': const [],
          'jobs': const [],
          'settings': const {},
          // The host's own Arabic idle line (no saved printers yet, start with discovery).
          'discovery': {'phase': 'idle', 'message': 'لا توجد طابعات محفوظة بعد، ابدأ بالاكتشاف'},
        };
      return null;
    });
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (context, child) => MediaQuery(data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)), child: child!),
      home: Scaffold(body: DiscoveryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pump(const Duration(milliseconds: 400));
    await t.pump(const Duration(milliseconds: 400));
    return b;
  }

  for (final scale in [1.0, 2.0]) {
    testWidgets('DiscoveryCountTilesShowTheWholeLabelAt320dp_x$scale', (t) async {
      final b = await pump(t, 'en', scale);
      final l10n = await AppLocalizations.delegate.load(const Locale('en'));
      await t.scrollUntilVisible(find.text(l10n.discConfirmed), 200, scrollable: find.byType(Scrollable).first);
      for (final label in [l10n.discScanned, l10n.discCandidates, l10n.discConfirmed]) {
        final finder = find.text(label);
        expect(finder, findsOneWidget, reason: label);
        final text = t.widget<Text>(finder);
        expect(text.maxLines, isNull, reason: '$label must wrap, not be cut');
        expect(text.overflow, isNot(TextOverflow.ellipsis), reason: label);
        final paragraph = t.renderObject<RenderParagraph>(finder);
        expect(paragraph.didExceedMaxLines, isFalse, reason: label);
      }
      expect(t.takeException(), isNull);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });
  }

  testWidgets('DiscoveryShowsNoArabicTextInTheEnglishLocale', (t) async {
    final b = await pump(t, 'en', 1.0);
    // The bridge's own start-up message is Arabic; the English screen must not show it.
    expect(b.discovery.message, matches(arabic));
    final seen = <String>[];
    void collect() {
      for (final w in t.widgetList<Text>(find.byType(Text))) {
        final s = w.data ?? w.textSpan?.toPlainText() ?? '';
        if (arabic.hasMatch(s)) seen.add(s);
      }
    }
    collect();
    final scrollable = find.byType(Scrollable);
    for (var k = 0; k < 20; k++) {
      await t.drag(scrollable.first, const Offset(0, -250));
      await t.pump(const Duration(milliseconds: 100));
      collect();
    }
    expect(seen, isEmpty, reason: 'Arabic text on the English screen: $seen');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('DiscoveryStillShowsTheHostMessageInArabic', (t) async {
    final b = await pump(t, 'ar', 1.0);
    expect(find.byKey(const ValueKey('disc-host-message')), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
