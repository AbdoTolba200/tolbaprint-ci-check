import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/confirm_sheet.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_state.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/gradient_hero.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/info_tile.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/ink_bar.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/pill_selector.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/premium_widgets.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/section_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/skeleton.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_badge.dart';

Widget _harness(Widget child) => MaterialApp(home: Scaffold(body: child));

/// Harness with animations disabled (skeleton shimmer / entrances render
/// static final states).
Widget _noMotionHarness(Widget child) => MaterialApp(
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
  group('theme tokens', () {
    test('TolbaSchemeEx resolves for both brightnesses', () {
      final light = buildTolbaTheme(Brightness.light);
      final dark = buildTolbaTheme(Brightness.dark);
      final exLight = light.extension<TolbaSchemeEx>();
      final exDark = dark.extension<TolbaSchemeEx>();
      expect(exLight, isNotNull);
      expect(exDark, isNotNull);
      expect(exLight!.surfaceAlt, isNot(exDark!.surfaceAlt));
      expect(exLight.onGradient, Colors.white);
    });

    test('TolbaSchemeEx lerp interpolates', () {
      final lerped = TolbaSchemeEx.light().lerp(TolbaSchemeEx.dark(), 0.5);
      expect(lerped.surfaceAlt, isNot(TolbaSchemeEx.light().surfaceAlt));
      expect(lerped.surfaceAlt, isNot(TolbaSchemeEx.dark().surfaceAlt));
    });

    test('TolbaMotion durations and presets exist', () {
      expect(TolbaMotion.instant, const Duration(milliseconds: 100));
      expect(TolbaMotion.fast, const Duration(milliseconds: 150));
      // Spec 50.73: nothing longer than 250 ms.
      expect(TolbaMotion.medium, const Duration(milliseconds: 220));
      expect(TolbaMotion.slow, const Duration(milliseconds: 250));
      expect(TolbaMotion.xslow, const Duration(milliseconds: 250));

      final controller = AnimationController(vsync: const TestVSync());
      final wrapped = TolbaMotion.fadeSlide(controller, const Text('x'));
      expect(wrapped, isA<FadeTransition>());
      final scaled = TolbaMotion.scaleFade(controller, const Text('y'));
      expect(scaled, isA<FadeTransition>());
      controller.dispose();
    });

    testWidgets('context.tolbaEx resolves from ambient theme', (tester) async {
      TolbaSchemeEx? captured;
      await tester.pumpWidget(MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        home: Builder(
          builder: (context) {
            captured = context.tolbaEx;
            return const SizedBox.shrink();
          },
        ),
      ));
      expect(captured, isNotNull);
    });
  });

  group('skeleton', () {
    testWidgets('SkeletonList renders the requested card count', (tester) async {
      await tester.pumpWidget(_noMotionHarness(const SkeletonList(itemCount: 3)));
      // 3 leading blocks + 3 cards x 2 text lines = 9 boxes.
      expect(find.byType(SkeletonBox), findsNWidgets(9));
      expect(find.byType(SkeletonCard), findsNWidgets(3));
    });

    testWidgets('SkeletonBox renders static base when animations disabled',
        (tester) async {
      await tester.pumpWidget(_noMotionHarness(
        const Center(child: SkeletonBox(width: 100, height: 12)),
      ));
      final paints = tester
          .widgetList<CustomPaint>(find.byWidgetPredicate(
            (w) => w is CustomPaint && w.painter is SkeletonShimmerPainter,
          ))
          .toList();
      expect(paints, isNotEmpty);
      expect((paints.first.painter as SkeletonShimmerPainter).progress, 0);
    });
  });

  group('empty_state', () {
    testWidgets('renders title, message and fires the action', (tester) async {
      var tapped = false;
      await tester.pumpWidget(_harness(EmptyState(
        icon: Icons.print_disabled_rounded,
        title: 'No printers yet',
        message: 'Discover printers on your network.',
        actionLabel: 'Discover',
        onAction: () => tapped = true,
      )));

      expect(find.text('No printers yet'), findsOneWidget);
      expect(find.text('Discover printers on your network.'), findsOneWidget);
      await tester.tap(find.text('Discover'));
      expect(tapped, isTrue);
    });

    testWidgets('renders without optional parts', (tester) async {
      await tester.pumpWidget(_harness(
        const EmptyState(icon: Icons.inbox_rounded, title: 'Nothing here'),
      ));
      expect(find.text('Nothing here'), findsOneWidget);
      expect(find.byType(FilledButton), findsNothing);
    });
  });

  group('section_card', () {
    testWidgets('shows header, trailing and content', (tester) async {
      await tester.pumpWidget(_harness(const SectionCard(
        title: 'Supplies',
        subtitle: 'Reported values only',
        trailing: Icon(Icons.refresh_rounded),
        child: Text('content'),
      )));
      expect(find.text('Supplies'), findsOneWidget);
      expect(find.text('Reported values only'), findsOneWidget);
      expect(find.text('content'), findsOneWidget);
      expect(find.byIcon(Icons.refresh_rounded), findsOneWidget);
    });
  });

  group('gradient_hero', () {
    testWidgets('renders leading icon and content slot', (tester) async {
      await tester.pumpWidget(_harness(const GradientHeroCard(
        leadingIcon: Icons.print_rounded,
        child: Text('Hello TolbaPrint'),
      )));
      expect(find.text('Hello TolbaPrint'), findsOneWidget);
      expect(find.byIcon(Icons.print_rounded), findsOneWidget);
    });
  });

  group('pill_selector', () {
    testWidgets('selects a pill and reports the value', (tester) async {
      String? selected;
      await tester.pumpWidget(_harness(PillSelector<String>(
        items: const [
          PillSelectorItem(value: 'all', label: 'All'),
          PillSelectorItem(value: 'fav', label: 'Favorites'),
        ],
        value: 'all',
        onSelected: (v) => selected = v,
      )));

      expect(find.text('All'), findsOneWidget);
      await tester.tap(find.text('Favorites'));
      await tester.pump();
      expect(selected, 'fav');
    });
  });

  group('info_tile', () {
    testWidgets('shows label/value and fires copy', (tester) async {
      var copied = false;
      await tester.pumpWidget(_harness(InfoTile(
        label: 'IP address',
        value: '192.168.1.50',
        mono: true,
        onCopy: () => copied = true,
        copyTooltip: 'Copy',
      )));
      expect(find.text('IP address'), findsOneWidget);
      expect(find.text('192.168.1.50'), findsOneWidget);
      await tester.tap(find.byIcon(Icons.copy_rounded));
      expect(copied, isTrue);
    });
  });

  group('ink_bar', () {
    testWidgets('reported level renders percent and colored fill',
        (tester) async {
      await tester.pumpWidget(_harness(const InkBar(
        label: 'Black',
        color: Color(0xFF17243A),
        level: 87,
      )));
      expect(find.text('87%'), findsOneWidget);
    });

    testWidgets('low level uses warning tint', (tester) async {
      await tester.pumpWidget(_harness(const InkBar(
        label: 'Cyan',
        color: Color(0xFF00AECB),
        level: 8,
      )));
      expect(find.text('8%'), findsOneWidget);
      final fill = tester.widget<Container>(
        find.descendant(
          of: find.byType(FractionallySizedBox),
          matching: find.byType(Container),
        ),
      );
      expect(fill.color, TolbaColors.warning);
    });

    testWidgets('unknown renders hatched state with caller note, no percent',
        (tester) async {
      await tester.pumpWidget(_harness(const InkBar.unknown(
        label: 'Magenta',
        note: 'Unknown',
      )));
      expect(find.text('Unknown'), findsOneWidget);
      expect(find.textContaining('%'), findsNothing);
    });

    testWidgets('not reported renders empty outlined track', (tester) async {
      await tester.pumpWidget(_harness(const InkBar.notReported(
        label: 'Yellow',
        note: 'Not reported',
      )));
      expect(find.text('Not reported'), findsOneWidget);
      // Empty outlined track: a Container carrying a border, no hatch painter.
      expect(
        find.byWidgetPredicate((w) =>
            w is Container &&
            w.decoration is BoxDecoration &&
            (w.decoration as BoxDecoration).border != null),
        findsOneWidget,
      );
    });
  });

  group('banner', () {
    testWidgets('renders message and fires optional action', (tester) async {
      var fired = false;
      await tester.pumpWidget(_harness(InlineBanner(
        variant: InlineBannerVariant.warning,
        message: 'Paper is low in tray 1.',
        actionLabel: 'Details',
        onAction: () => fired = true,
      )));
      expect(find.text('Paper is low in tray 1.'), findsOneWidget);
      await tester.tap(find.text('Details'));
      expect(fired, isTrue);
    });

    test('variants map to the honest colors', () {
      expect(InlineBanner.colorFor(InlineBannerVariant.info), TolbaColors.primary);
      expect(InlineBanner.colorFor(InlineBannerVariant.warning), TolbaColors.warning);
      expect(InlineBanner.colorFor(InlineBannerVariant.critical), TolbaColors.error);
    });
  });

  group('confirm_sheet', () {
    testWidgets('returns true on confirm', (tester) async {
      late Future<bool> result;
      await tester.pumpWidget(_harness(Builder(
        builder: (context) => Center(
          child: TextButton(
            onPressed: () {
              result = showConfirmSheet(
                context,
                title: 'Delete printer?',
                message: 'This cannot be undone.',
                confirmLabel: 'Delete',
                cancelLabel: 'Cancel',
              );
            },
            child: const Text('open'),
          ),
        ),
      )));

      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Delete'));
      await tester.pumpAndSettle();
      expect(await result, isTrue);
    });

    testWidgets('returns false on cancel', (tester) async {
      late Future<bool> result;
      await tester.pumpWidget(_harness(Builder(
        builder: (context) => Center(
          child: TextButton(
            onPressed: () {
              result = showConfirmSheet(
                context,
                title: 'Clear history?',
                message: 'All jobs will be cleared.',
                confirmLabel: 'Clear',
                cancelLabel: 'Cancel',
              );
            },
            child: const Text('open'),
          ),
        ),
      )));

      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(await result, isFalse);
    });
  });

  group('status_badge', () {
    testWidgets('renders caller label and maps variants to colors',
        (tester) async {
      await tester.pumpWidget(_harness(const Column(children: [
        StatusBadge(label: 'Online', variant: StatusBadgeVariant.online),
        StatusBadge(label: 'Offline', variant: StatusBadgeVariant.offline),
        StatusBadge(label: 'Unknown', variant: StatusBadgeVariant.unknown),
      ])));
      expect(find.text('Online'), findsOneWidget);
      expect(find.text('Offline'), findsOneWidget);
      expect(find.text('Unknown'), findsOneWidget);

      expect(StatusBadge.dotColor(StatusBadgeVariant.online), TolbaColors.success);
      expect(StatusBadge.dotColor(StatusBadgeVariant.offline), TolbaColors.error);
      expect(StatusBadge.dotColor(StatusBadgeVariant.low), TolbaColors.warning);
      expect(
        StatusBadge.dotColor(StatusBadgeVariant.unknown),
        isNot(TolbaColors.success),
      );
    });
  });

  group('motion', () {
    testWidgets('StaggeredEntrance settles to fully visible', (tester) async {
      await tester.pumpWidget(_harness(const StaggeredEntrance(
        index: 2,
        child: Text('staggered'),
      )));
      // Advance fake time past the index-based stagger delay, then settle.
      await tester.pump(const Duration(milliseconds: 200));
      await tester.pumpAndSettle();
      final fades = tester.widgetList<FadeTransition>(find.ancestor(
        of: find.text('staggered'),
        matching: find.byType(FadeTransition),
      ));
      expect(fades, isNotEmpty);
      for (final f in fades) {
        expect(f.opacity.value, 1);
      }
      expect(find.text('staggered'), findsOneWidget);
    });

    testWidgets('FadeSlideIn replays when trigger flips', (tester) async {
      var trigger = false;
      late StateSetter setOuter;
      await tester.pumpWidget(_harness(StatefulBuilder(
        builder: (context, setState) {
          setOuter = setState;
          return FadeSlideIn(trigger: trigger, child: const Text('fade'));
        },
      )));
      await tester.pumpAndSettle();
      expect(find.text('fade'), findsOneWidget);

      setOuter(() => trigger = true);
      await tester.pump(const Duration(milliseconds: 10));
      // Mid-replay at least one ancestor fade is still below 1.
      final fades = tester.widgetList<FadeTransition>(find.ancestor(
        of: find.text('fade'),
        matching: find.byType(FadeTransition),
      ));
      expect(fades.any((f) => f.opacity.value < 1), isTrue);
      await tester.pumpAndSettle();
    });

    testWidgets('CountUpText settles on the exact value', (tester) async {
      await tester.pumpWidget(_harness(const CountUpText(value: 42)));
      await tester.pumpAndSettle();
      expect(find.text('42'), findsOneWidget);
    });
  });

  group('premium_widgets backward compatibility', () {
    testWidgets('PremiumButton fires with the original signature',
        (tester) async {
      var pressed = false;
      await tester.pumpWidget(_harness(PremiumButton(
        onPressed: () => pressed = true,
        label: 'Print now',
        icon: Icons.print_rounded,
      )));
      expect(find.text('Print now'), findsOneWidget);
      await tester.tap(find.text('Print now'));
      expect(pressed, isTrue);
    });

    testWidgets('disabled PremiumButton does not fire', (tester) async {
      var pressed = false;
      await tester.pumpWidget(_harness(PremiumButton(
        onPressed: null,
        label: 'Print now',
      )));
      await tester.tap(find.text('Print now'), warnIfMissed: false);
      expect(pressed, isFalse);
    });

    testWidgets('GlassCard keeps its original signature and renders child',
        (tester) async {
      await tester.pumpWidget(_harness(const GlassCard(
        padding: EdgeInsets.all(8),
        borderRadius: 12,
        child: Text('glass'),
      )));
      expect(find.text('glass'), findsOneWidget);
    });

    testWidgets('BackgroundGlows settles (one-shot entrance)', (tester) async {
      await tester.pumpWidget(_harness(const Stack(children: [BackgroundGlows()])));
      await tester.pumpAndSettle(); // must settle — no infinite loops
      expect(find.byType(BackgroundGlows), findsOneWidget);
    });
  });
}
