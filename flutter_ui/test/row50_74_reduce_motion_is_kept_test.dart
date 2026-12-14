import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_art.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/splash_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_fix_animation.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_web_animation.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/skeleton.dart';

/// Row 50.74: the system's reduce-motion setting is respected, and every unnecessary animation stops
/// when it is on.
///
/// The row's own note on the page said the sweep skipped ai_assistant_screen.dart by name. It does not:
/// that exclusion is gone. What the sweep could not see was bigger - it only flagged
/// `duration: TolbaMotion.<not of>`, so a widget that animated with a Duration literal and never
/// mentioned TolbaMotion passed it. Ten such literals were in the tree; this file closes that hole from
/// two directions:
///
///  1. the sweep now also refuses a Duration literal in an animation position, with an explicit allowlist
///     of the ten that are not transitions - loop periods and two timers - each with the reason it stays,
///     and a per-file count so a new literal in an allowlisted file still fails;
///  2. a run: each repeating or one-shot widget is mounted with disableAnimations on and must schedule no
///     frames, and mounted with it off and must schedule some - so the assertion cannot pass by the widget
///     having stopped animating for some other reason.
///
/// The splash is measured by its halo's size instead of by frames, because Flutter's own
/// CircularProgressIndicator keeps ticking there whatever the app does; the halo is the app's own motion.
///
/// What must turn these red:
///  - a new `duration: Duration(...)` anywhere outside the allowlist: the sweep;
///  - a loop that stops parking itself: its no-frames case, and the halo case for the splash;
///  - a widget that no longer animates at all: its positive control.
///
/// What this does not do: it does not measure how anything looks, and it does not cover the implicit
/// animations (AnimatedRotation, AnimatedContainer, TweenAnimationBuilder) by mounting their screens. Those
/// are proved by composition - TolbaMotion.of returns zero under reduce motion (motion_rules_test.dart,
/// row 74) and the sweep forbids them from using a literal - and the patch says so rather than implying a
/// run that did not happen.
class _Allowance {
  const _Allowance(this.count, this.reason);
  final int count;
  final String reason;
}

/// Every `duration:` that carries a Duration literal instead of TolbaMotion.of, and why it is not a
/// transition. A loop period is how long one turn of a decoration takes; the loop itself stops under reduce
/// motion, which the run below proves one widget at a time.
const Map<String, _Allowance> _literalDurationAllowlist = {
  'lib/src/widgets/printer_visual_panel.dart': _Allowance(3,
      'a 6-second photo deadline timer, and the two decorative pulse loop periods; both pulses park themselves and stop ticking under reduce motion'),
  'lib/src/widgets/skeleton.dart': _Allowance(1,
      'the shimmer loop period; the controller stops and the block is painted still under reduce motion'),
  'lib/src/widgets/fault_fix_animation.dart': _Allowance(1,
      'the one-shot explainer period; the controller stops and the still frame is drawn under reduce motion'),
  'lib/src/widgets/fault_web_animation.dart': _Allowance(2,
      'the loop period and the total the drawing is built from; the controller stops under reduce motion'),
  'lib/src/screens/splash_screen.dart': _Allowance(1,
      'the pulse loop period; the controller stops and holds _stillFrame under reduce motion'),
  'lib/src/guides/guide_art.dart': _Allowance(1,
      'the drawing period; the controller stops and holds its last frame under reduce motion'),
  'lib/src/app.dart': _Allowance(1,
      'a SnackBar display time: how long a message stays, not how it moves'),
};

Widget _harness(Widget child, {required bool reduce}) => MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: MediaQuery(
        data: MediaQueryData(disableAnimations: reduce),
        child: Scaffold(body: Center(child: child)),
      ),
    );

void main() {
  test('row 50.74: no animation takes a duration from TolbaMotion without of', () {
    final bad = <String>[];
    for (final e in Directory('lib').listSync(recursive: true)) {
      if (e is! File || !e.path.endsWith('.dart')) continue;
      if (e.path.endsWith('app_theme.dart') || e.path.endsWith('widgets/motion.dart')) continue;
      final lines = e.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        if (RegExp(r'duration:\s*TolbaMotion\.(?!of)').hasMatch(lines[i])) {
          bad.add('${e.path}:${i + 1}');
        }
      }
    }
    expect(bad, isEmpty, reason: 'these ignore reduce motion: $bad');
  });

  test('row 50.74: a Duration literal in an animation position is allowed only where it is not a transition', () {
    final found = <String, int>{};
    for (final e in Directory('lib').listSync(recursive: true)) {
      if (e is! File || !e.path.endsWith('.dart')) continue;
      if (e.path.endsWith('app_theme.dart') || e.path.endsWith('widgets/motion.dart')) continue;
      final lines = e.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        if (RegExp(r'duration:\s*(const\s+)?Duration\(').hasMatch(lines[i])) {
          found[e.path] = (found[e.path] ?? 0) + 1;
        }
      }
    }

    // Named, counted, and explained. A new literal in one of these files fails the count; a literal
    // anywhere else fails the set.
    expect(
      found,
      {for (final entry in _literalDurationAllowlist.entries) entry.key: entry.value.count},
      reason: 'a Duration literal in an animation position must go through TolbaMotion.of, or be added '
          'to the allowlist above with the reason it is not a transition. Found: $found',
    );
  });

  testWidgets('row 50.74: the skeleton stops shimmering and paints a still block', (tester) async {
    await tester.pumpWidget(_harness(const SkeletonBox(width: 120), reduce: false));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, greaterThan(0),
        reason: 'control: the shimmer runs when motion is allowed');

    await tester.pumpWidget(_harness(const SkeletonBox(width: 120), reduce: true));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, 0,
        reason: 'with reduce motion on the shimmer must schedule no frames');
    expect(find.byType(SkeletonBox), findsOneWidget, reason: 'the block is still drawn, just still');
  });

  testWidgets('row 50.74: the fault explainer holds its still frame', (tester) async {
    await tester.pumpWidget(_harness(const FaultFixAnimation(appAction: 'wait'), reduce: false));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, greaterThan(0),
        reason: 'control: the explainer plays when motion is allowed');

    await tester.pumpWidget(_harness(const FaultFixAnimation(appAction: 'wait'), reduce: true));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, 0,
        reason: 'with reduce motion on the explainer must not play');
    expect(find.byKey(FaultFixAnimation.stillKey), findsOneWidget,
        reason: 'and it must draw its still frame rather than nothing');
  });

  testWidgets('row 50.74: the web-search explainer stops looping', (tester) async {
    await tester.pumpWidget(_harness(const FaultWebSearchAnimation(), reduce: false));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, greaterThan(0),
        reason: 'control: the search animation loops when motion is allowed');

    await tester.pumpWidget(_harness(const FaultWebSearchAnimation(), reduce: true));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, 0,
        reason: 'with reduce motion on it must not loop');
    expect(find.byKey(FaultWebSearchAnimation.stillKey), findsOneWidget,
        reason: 'and it must draw its still frame');
  });

  testWidgets('row 50.74: a guide drawing holds its last frame', (tester) async {
    await tester.pumpWidget(_harness(const GuideArtView(art: GuideArt.powerOff), reduce: false));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, greaterThan(0),
        reason: 'control: the drawing plays when motion is allowed');

    await tester.pumpWidget(_harness(const GuideArtView(art: GuideArt.powerOff), reduce: true));
    await tester.pump();
    expect(tester.binding.transientCallbackCount, 0,
        reason: 'with reduce motion on the drawing must not play');
  });

  testWidgets('row 50.74: the splash halo holds one size instead of breathing', (tester) async {
    await tester.pumpWidget(_harness(
        const TolbaSplashScreen(statusText: 'جاري تهيئة الاتصال'), reduce: true));
    await tester.pump();
    final first = tester.getSize(find.byKey(const Key('splash-halo'))).width;
    await tester.pump(const Duration(milliseconds: 400));
    final second = tester.getSize(find.byKey(const Key('splash-halo'))).width;

    expect(second, first,
        reason: 'the halo breathes while connecting; with reduce motion on it must hold one size, '
            'and it measured $first then $second');

    // The control: with motion allowed the same measurement moves, so the assertion above is about the
    // setting and not about a halo that never animates.
    await tester.pumpWidget(_harness(
        const TolbaSplashScreen(statusText: 'جاري تهيئة الاتصال'), reduce: false));
    await tester.pump();
    final moving1 = tester.getSize(find.byKey(const Key('splash-halo'))).width;
    await tester.pump(const Duration(milliseconds: 400));
    final moving2 = tester.getSize(find.byKey(const Key('splash-halo'))).width;
    expect(moving2, isNot(moving1),
        reason: 'control: the halo must breathe when motion is allowed');
  });
}
