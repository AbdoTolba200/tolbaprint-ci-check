import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 50.75, the 200% clause: "text scaling up to 200% without cut text or
/// overlapping elements" (دعم تكبير الخط حتى 200% دون قطع نص أو تراكب عناصر).
///
/// The row's other two clauses are measured elsewhere: the 48dp targets by
/// tap_targets_test.dart, which pumps these same four screens at both scales,
/// and the AA floor by theme_contrast_test.dart. What neither reads is what the
/// 200% actually does to the drawn text - a screen can pass a "no overflow"
/// check at 200% while ignoring the system scale completely, because nothing
/// grows and so nothing overflows. That is the witness this file adds:
///
///  * the same sentence measures twice as wide at 200% as at 100%, measured off
///    the laid-out paragraph, so a tree that drops the system text scaler fails;
///  * the screens still lay out at 200% without a single overflow exception;
///  * the one sentence on these screens that the cap on a hint's lines had been
///    cutting at 200% is drawn whole - the row says no cut text, and a hint that
///    is whole at 100% and ellipsized at 200% is exactly the defect it names.
///
/// The numbers come from the render tree. Nothing here reads a widget's field:
/// a TextScaler passed to MediaQuery proves only that the test asked, and the
/// point of the row is what the screen did with it.

/// The laid-out paragraphs of the tree, icon glyphs left out.
///
/// An icon is a paragraph of one private-use codepoint drawn at the Icon's own
/// fixed size, so it does not follow the text scale and is not text the row is
/// about.
List<RenderParagraph> textParagraphs(WidgetTester t) => t.allRenderObjects
    .whereType<RenderParagraph>()
    .where((p) => p.hasSize && !p.size.isEmpty)
    .where((p) => !_isIcon(p.text.toPlainText(includeSemanticsLabels: false)))
    .toList(growable: false);

bool _isIcon(String s) {
  if (s.isEmpty) return false;
  for (final r in s.runes) {
    if (!(r >= 0xE000 && r <= 0xF8FF) && r < 0xF0000) return false;
  }
  return true;
}

String _plain(RenderParagraph p) => p.text.toPlainText(includeSemanticsLabels: false);

Future<void> pumpScreen(WidgetTester t, Widget screen, double scale) async {
  t.view.physicalSize = const Size(360, 740);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    theme: buildTolbaTheme(Brightness.light),
    locale: const Locale('ar'),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    builder: (c, w) => MediaQuery(
      data: MediaQuery.of(c).copyWith(textScaler: TextScaler.linear(scale)),
      child: Directionality(textDirection: TextDirection.rtl, child: w!),
    ),
    home: Scaffold(body: screen),
  ));
  await t.pump();
  // Past the worst-case StaggeredEntrance stagger, then to the end of the
  // entrance animations, so the sections that draw text have mounted.
  await t.pump(const Duration(milliseconds: 600));
  await t.pump(const Duration(milliseconds: 400));
}

void main() {
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    // An empty host: each screen draws its own text rather than a list it
    // never received, so the same sentences exist at both scales.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  final screens = <String, Widget Function()>{
    'discovery results': () =>
        DiscoveryResultsScreen(bridge: TolbaBridge(), setSection: (_) {}),
    'job history': () =>
        JobHistoryScreen(bridge: TolbaBridge(), setSection: (_) {}),
    'settings': () => SettingsScreen(
          bridge: TolbaBridge(),
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
    'diagnostics': () => DiagnosticsScreen(bridge: TolbaBridge()),
  };

  screens.forEach((name, build) {
    testWidgets('$name draws its text at twice the width at 200%', (t) async {
      // The measurement is the paragraph's own unwrapped width: the sentence
      // laid out on one line. It follows the font size exactly, and unlike a
      // box height it does not move when a narrow slot reflows the text into a
      // different number of lines at the larger scale.
      Future<Map<String, double>> widths(double scale) async {
        await pumpScreen(t, build(), scale);
        final out = <String, double>{};
        for (final p in textParagraphs(t)) {
          final text = _plain(p);
          if (text.trim().isEmpty) continue;
          // Keyed by the role's own size as well as the sentence: one sentence can
          // be drawn in two roles on one screen, and two roles are two styles.
          final key = '$text@${p.text.style?.fontSize}';
          final w = p.getMaxIntrinsicWidth(double.infinity);
          final seen = out[key];
          if (seen == null || w > seen) out[key] = w;
        }
        return out;
      }

      final at100 = await widths(1.0);
      expect(at100, isNotEmpty, reason: '$name drew no text at 100%');
      final at200 = await widths(2.0);

      final notScaled = <String>[];
      var compared = 0;
      at100.forEach((text, w100) {
        final w200 = at200[text];
        if (w200 == null || w100 <= 0) return;
        compared++;
        // Twice the font size is twice the unwrapped width. The floor is 1.8 and
        // not 1.95 to leave room for hinting and glyph rounding; an ignored
        // scaler is 1.0.
        if (w200 < w100 * 1.8) {
          notScaled.add('"$text" ${w100.toStringAsFixed(1)} -> ${w200.toStringAsFixed(1)}');
        }
      });
      expect(compared, greaterThan(0),
          reason: '$name: no sentence was drawn at both scales, so nothing was measured');
      expect(notScaled, isEmpty,
          reason: '$name drew this text at the same size at 200% as at 100%, '
              'so the system scale never reached it: ${notScaled.join('; ')}');
    });

    testWidgets('$name still lays out at 200% with nothing overflowing', (t) async {
      await pumpScreen(t, build(), 2.0);
      expect(t.takeException(), isNull,
          reason: '$name overflowed its own layout at 200%');
      expect(textParagraphs(t), isNotEmpty,
          reason: '$name drew no text at all at 200%');
    });
  });

  testWidgets('the discovery search hint is drawn whole at 200%', (t) async {
    await pumpScreen(
        t, DiscoveryResultsScreen(bridge: TolbaBridge(), setSection: (_) {}), 2.0);
    final l10n = AppLocalizations.of(t.element(find.byType(DiscoveryResultsScreen)));
    final hints = textParagraphs(t)
        .where((p) => _plain(p) == l10n.searchHint)
        .toList(growable: false);
    expect(hints, isNotEmpty,
        reason: 'the search hint was not drawn at all at 200%, so this measured nothing');
    final cut = hints.where((p) => p.didExceedMaxLines).length;
    expect(cut, 0,
        reason: 'the search hint needs more lines than it is allowed at 200%, '
            'so the rest of the sentence is not drawn');
  });
}
