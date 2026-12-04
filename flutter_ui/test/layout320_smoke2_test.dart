import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_state.dart';

/// Smoke v2 (emulator, 320 dp): the third counter label broke mid-word ("Confirme" / "d printers"), and the
/// Files step 1 empty state lost its two text lines under the bottom edge.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Future<TolbaBridge> pump(WidgetTester t, Widget Function(TolbaBridge) screen,
      {required String lang, required Size size, required double scale, Map<String, Object?> extra = const {}}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}, ...extra};
      return null;
    });
    t.view.physicalSize = size;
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
      home: Scaffold(body: screen(b)),
    ));
    await t.pump(const Duration(milliseconds: 400));
    await t.pump(const Duration(milliseconds: 400));
    return b;
  }

  // No word of a label may be broken: every label line, laid out, holds whole words only.
  void expectNoMidWordBreak(WidgetTester t, String label) {
    final finder = find.text(label);
    expect(finder, findsOneWidget, reason: label);
    final box = t.renderObject<RenderParagraph>(finder);
    final width = box.size.width;
    for (final word in label.split(' ')) {
      final p = TextPainter(
        text: TextSpan(text: word, style: t.widget<Text>(finder).style ?? DefaultTextStyle.of(t.element(finder)).style),
        textDirection: TextDirection.ltr,
        textScaler: MediaQuery.textScalerOf(t.element(finder)),
      )..layout();
      expect(p.width, lessThanOrEqualTo(width + 0.5), reason: '"$word" of "$label" does not fit its box ($width), so it would break mid-word');
    }
    expect(box.didExceedMaxLines, isFalse);
  }

  final sizes = {'320x640': const Size(320, 640), '360x640': const Size(360, 640), '411x800': const Size(411, 800)};
  for (final lang in ['en', 'ar']) {
    for (final s in sizes.entries) {
      for (final scale in [1.0, 1.3, 2.0]) {
        testWidgets('DiscoveryCounters_NoMidWordBreak_${lang}_${s.key}_x$scale', (t) async {
          final b = await pump(t, (b) => DiscoveryScreen(bridge: b, setSection: (_) {}), lang: lang, size: s.value, scale: scale);
          final l10n = await AppLocalizations.delegate.load(Locale(lang));
          await t.scrollUntilVisible(find.text(l10n.discConfirmed), 200, scrollable: find.byType(Scrollable).first);
          for (final label in [l10n.discScanned, l10n.discCandidates, l10n.discConfirmed]) {
            expectNoMidWordBreak(t, label);
          }
          expect(t.takeException(), isNull);
          await t.pumpWidget(const SizedBox());
          b.dispose();
        });
      }
    }
  }

  // Files step 1 empty state: nothing chosen yet, core answered ('preview' present with no source).
  for (final lang in ['en', 'ar']) {
    for (final scale in [1.0]) {
      testWidgets('FilesStep1EmptyState_TextFitsAboveTheBottomEdge_${lang}_320x640_x$scale', (t) async {
        final b = await pump(t, (b) => PrintSourceScreen(bridge: b, setSection: (_) {}),
            lang: lang, size: const Size(320, 640), scale: scale, extra: {'preview': <String, Object?>{}});
        final l10n = await AppLocalizations.delegate.load(Locale(lang));
        expect(find.text(l10n.previewNoFileTitle), findsOneWidget);
        // The empty state's own text lines, with no scrolling: both must be fully above the app's bottom bar
        // (about 72 dp of the 640 dp screen), not clipped by it.
        final texts = find.descendant(of: find.byType(EmptyState), matching: find.byType(Text));
        expect(texts, findsNWidgets(2));
        final bottom = t.getRect(texts.last).bottom;
        expect(bottom, lessThanOrEqualTo(640 - 72), reason: 'the empty-state message ends at $bottom, under the bottom bar');
        expect(t.takeException(), isNull);
        await t.pumpWidget(const SizedBox());
        b.dispose();
      });
    }
  }
}
