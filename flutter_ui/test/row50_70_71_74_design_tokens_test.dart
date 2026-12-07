import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

/// Rows 50.70 (the theme is built from the design tokens), 50.71 (Cairo is the
/// app font, and the files ship with it) and 50.74 (with the system's reduce
/// motion on, an entrance is already finished on the first frame).
///
/// These assert what the app draws, not that a constant exists: each one fails
/// when the theme stops reading the token, when the font is swapped, and when
/// the reduce-motion branch is removed.

Widget _noMotion(Widget child) => MaterialApp(
      home: Builder(
        builder: (context) => Scaffold(
          body: MediaQuery(
            data: MediaQuery.of(context).copyWith(disableAnimations: true),
            child: child,
          ),
        ),
      ),
    );

void main() {
  group('row 50.70: the theme is built from the tokens', () {
    test('both brightnesses take their colours from TolbaColors', () {
      final light = buildTolbaTheme(Brightness.light);
      final dark = buildTolbaTheme(Brightness.dark);
      expect(light.colorScheme.primary, TolbaColors.primary);
      expect(dark.colorScheme.primary, TolbaColors.primary);
      expect(light.colorScheme.secondary, TolbaColors.accent);
      // The dark scheme takes the dark error token; errorOnDark exists for exactly this, and this
      // assertion predates it.
      expect(dark.colorScheme.error, TolbaColors.errorOnDark);
      // The light scheme's error is errorStrong, not the brand red. The brand red reads at 3.60
      // on the app background and 3.76 on white, under the 4.5 AA floor, and ColorScheme.error is
      // what InputDecoration error text and every other error sentence take; icons and borders
      // keep the brand red (app_theme.dart:51-57, spec row 50.75). This assertion predates that
      // token. The row it guards is that the theme reads the tokens, and it still does.
      expect(light.colorScheme.error, TolbaColors.errorStrong);
      expect(light.colorScheme.brightness, Brightness.light);
      expect(dark.colorScheme.brightness, Brightness.dark);
      // The extra scheme travels with the theme, so a widget can read it from context.
      expect(light.extension<TolbaSchemeEx>(), isNotNull);
      expect(dark.extension<TolbaSchemeEx>(), isNotNull);
      expect(identical(dark.extension<TolbaSchemeEx>(), light.extension<TolbaSchemeEx>()), isFalse,
          reason: 'dark and light are two schemes, not one shared object');
    });
  });

  group('row 50.71: Cairo is the app font', () {
    test('the theme sets Cairo on the text roles it builds', () {
      final theme = buildTolbaTheme(Brightness.light);
      expect(theme.textTheme.bodyMedium?.fontFamily, 'Cairo');
      expect(theme.textTheme.titleLarge?.fontFamily, 'Cairo');
      expect(theme.textTheme.displayLarge?.fontFamily, 'Cairo');
    });

    testWidgets('text drawn under that theme resolves to Cairo', (tester) async {
      await tester.pumpWidget(MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        home: const Scaffold(body: Text('مرحبا', key: Key('cairo-sample'))),
      ));
      final resolved = DefaultTextStyle.of(tester.element(find.byKey(const Key('cairo-sample')))).style;
      expect(resolved.fontFamily, 'Cairo');
    });

    test('the Cairo files are bundled with the app', () async {
      for (final weight in ['Regular', 'Medium', 'SemiBold', 'Bold', 'ExtraBold']) {
        final data = await rootBundle.load('assets/fonts/Cairo-$weight.ttf');
        expect(data, isNotNull, reason: 'Cairo-$weight.ttf is not bundled with the app');
      }
    });
  });

  group('row 50.74: reduce motion', () {
    testWidgets('an entrance is already finished on the first frame when motion is off', (tester) async {
      await tester.pumpWidget(_noMotion(const StaggeredEntrance(index: 3, child: Text('ready'))));
      await tester.pump(); // no time passes: the stagger delay has not elapsed
      expect(find.text('ready'), findsOneWidget);
      // Scoped to the entrance itself: the route's own page transition is a FadeTransition too.
      expect(
        find.descendant(of: find.byType(StaggeredEntrance), matching: find.byType(FadeTransition)),
        findsNothing,
        reason: 'with motion off the child is drawn, not faded in',
      );
      // The entrance still armed its stagger timer; let it run out before the tree goes.
      await tester.pump(const Duration(milliseconds: 600));
    });

    testWidgets('the same entrance does fade in when motion is allowed', (tester) async {
      await tester.pumpWidget(const MaterialApp(
        home: Scaffold(body: StaggeredEntrance(index: 3, child: Text('ready'))),
      ));
      await tester.pump();
      final fades = tester.widgetList<FadeTransition>(
        find.descendant(of: find.byType(StaggeredEntrance), matching: find.byType(FadeTransition)),
      );
      expect(fades, isNotEmpty, reason: 'with motion on there is an entrance to run');
      expect(fades.any((f) => f.opacity.value < 1), isTrue);
      // The stagger timer is a plain Future.delayed, so time has to be advanced by hand.
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pumpAndSettle();
    });

    testWidgets('TolbaMotion.of collapses a duration to zero only when motion is off', (tester) async {
      var off = TolbaMotion.medium;
      var on = Duration.zero;
      await tester.pumpWidget(_noMotion(Builder(builder: (c) {
        off = TolbaMotion.of(c, TolbaMotion.medium);
        return const SizedBox();
      })));
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(body: Builder(builder: (c) {
          on = TolbaMotion.of(c, TolbaMotion.medium);
          return const SizedBox();
        })),
      ));
      expect(off, Duration.zero);
      expect(on, TolbaMotion.medium);
    });
  });
}
