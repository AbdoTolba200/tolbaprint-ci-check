import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/app_shell.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

/// Five things seen on the 320x640 emulator walk: a Continue button that looked broken, a truncated search hint,
/// weak Home stat cards, a double blob behind the active tab, and a small faint Skip. Judged from screenshots, so
/// each test asserts the measurable part of what was seen.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  double contrast(Color a, Color b) {
    final la = a.computeLuminance(), lb = b.computeLuminance();
    final hi = la > lb ? la : lb, lo = la > lb ? lb : la;
    return (hi + 0.05) / (lo + 0.05);
  }

  Future<TolbaBridge> bridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}};
      if (c.method == 'getDiscoveryHistory') return <dynamic>[];
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> pump(WidgetTester t, String lang, Brightness br, Widget home) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      theme: buildTolbaTheme(br),
      home: home,
    ));
    await t.pump(const Duration(seconds: 1));
    await t.pump(const Duration(seconds: 1));
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('PrintersContinueSaysWhyItIsOffAndLooksLikeAButtonThatIsOff_$lang', (t) async {
      final b = await bridge();
      await pump(t, lang, Brightness.light, AnimatedBuilder(animation: b, builder: (_, __) => Scaffold(body: DiscoveryResultsScreen(bridge: b, setSection: (_) {}))));
      final l = AppLocalizations.of(t.element(find.byType(DiscoveryResultsScreen)));
      // No file chosen: the reason is a sentence under the buttons.
      expect(find.byKey(const Key('discovery-continue-reason')), findsOneWidget);
      expect(find.text(l.chooseFileFirst), findsWidgets);
      // The off button is not a faded one: no Opacity above it, its label reads at normal contrast.
      expect(find.ancestor(of: find.byKey(const Key('discovery-continue')), matching: find.byType(Opacity)), findsNothing);
      final scheme = Theme.of(t.element(find.byType(DiscoveryResultsScreen))).colorScheme;
      final label = t.widget<Text>(find.descendant(of: find.byKey(const Key('discovery-continue')), matching: find.text(l.continueLabel)));
      expect(contrast(label.style!.color!, scheme.surfaceContainerHighest), greaterThanOrEqualTo(4.5));
      expect(t.takeException(), isNull);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });

    testWidgets('PrintersSearchHintIsNotTruncatedAt320_$lang', (t) async {
      final b = await bridge();
      await pump(t, lang, Brightness.light, AnimatedBuilder(animation: b, builder: (_, __) => Scaffold(body: DiscoveryResultsScreen(bridge: b, setSection: (_) {}))));
      final l = AppLocalizations.of(t.element(find.byType(DiscoveryResultsScreen)));
      final hint = find.text(l.searchHint);
      expect(hint, findsOneWidget);
      final para = t.renderObject<RenderParagraph>(hint);
      expect(para.didExceedMaxLines, isFalse);
      expect(t.takeException(), isNull);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });

    for (final br in [Brightness.light, Brightness.dark]) {
      testWidgets('HomeStatCardsNumbersStandOut_${lang}_${br.name}', (t) async {
        final b = await bridge();
        await pump(t, lang, br, DashboardScreen(bridge: b, setSection: (AppSection _) {}));
        final scheme = Theme.of(t.element(find.byType(DashboardScreen))).colorScheme;
        // The strip is a lazy list item: scroll down until it is built.
        for (var k = 0; k < 20 && find.byKey(const Key('dash-stat-value')).evaluate().length < 5; k++) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -150));
          await t.pump();
        }
        await t.pump(const Duration(seconds: 1));
        final values = find.byKey(const Key('dash-stat-value'));
        final labels = find.byKey(const Key('dash-stat-label'));
        // 19.11 names five tiles for a dashboard with no printers: connected, unavailable,
        // active jobs, alerts, completed. The unknown tile is conditional and is absent here.
        // Asserted by name as well as by count, so a tile added later fails by naming itself
        // instead of by quietly changing a number nobody was told about.
        expect(values, findsNWidgets(5));
        expect(labels, findsNWidgets(5));
        final l = AppLocalizations.of(t.element(find.byType(DashboardScreen)));
        expect(find.text(l.dashStatConnected), findsOneWidget);
        expect(find.text(l.dashStatUnavailable), findsOneWidget);
        expect(find.text(l.dashStatActiveJobs), findsOneWidget);
        expect(find.text(l.navAlerts), findsOneWidget);
        expect(find.text(l.dashStatCompleted), findsOneWidget);
        expect(find.byKey(const ValueKey('dash-stat-unknown')), findsNothing);
        for (var i = 0; i < 5; i++) {
          final v = t.widget<CountUpText>(values.at(i)).style!;
          expect(v.fontSize, greaterThanOrEqualTo(22));
          expect(v.fontWeight, FontWeight.w900);
          // The tile is a solid surface: ink against it is the ratio the eye gets.
          expect(contrast(v.color!, scheme.surface), greaterThanOrEqualTo(7.0), reason: 'number $i');
          final lb = t.widget<Text>(labels.at(i)).style!;
          expect(contrast(lb.color!, scheme.surface), greaterThanOrEqualTo(4.5), reason: 'label $i');
        }
        expect(t.takeException(), isNull);
        await t.pumpWidget(const SizedBox());
        b.dispose();
      });
    }

    testWidgets('OnboardingSkipIsReadableAndEasyToHit_$lang', (t) async {
      await pump(t, lang, Brightness.light, TolbaOnboardingScreen(pages: onboardingPages, onDone: () {}));
      final skip = find.byKey(const Key('onb-skip'));
      final l = AppLocalizations.of(t.element(skip));
      final text = t.widget<Text>(find.descendant(of: skip, matching: find.text(l.onbSkip)));
      expect(text.style!.fontSize, greaterThanOrEqualTo(16));
      expect(contrast(text.style!.color!, TolbaColors.lightBg), greaterThanOrEqualTo(7.0));
      expect(t.getSize(skip).height, greaterThanOrEqualTo(48));
      expect(t.takeException(), isNull);
    });
  }

  testWidgets('ActiveTabIconHasNoSecondBlobBehindIt', (t) async {
    final b = TolbaBridge();
    // The bridge rule (test/NOTES_widget_pumping.md): released in the test body, not in a teardown.
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      theme: buildTolbaTheme(Brightness.light),
      home: TolbaAppShell(
        bridge: b,
        destinations: AppDestination.defaultSet,
        activeSection: AppSection.dashboard,
        pageBuilder: (context, section) => const SizedBox(),
        setSection: (_) {},
      ),
    ));
    await t.pump(const Duration(seconds: 1));
    final bar = find.byType(NavigationBar);
    expect(bar, findsOneWidget);
    // No filled circle behind the selected icon (the old second blob).
    final circles = find.descendant(
      of: bar,
      matching: find.byWidgetPredicate((w) => w is DecoratedBox && w.decoration is BoxDecoration && (w.decoration as BoxDecoration).shape == BoxShape.circle),
    );
    expect(circles, findsNothing);
    // The selected icon is the plain 26 px icon in the primary colour, with no padded wrapper that could stick out
    // of the bar's pill.
    final icon = find.descendant(of: bar, matching: find.byIcon(AppDestination.defaultSet.first.icon)).first;
    expect(t.getSize(icon).width, 26);
    expect(t.widget<Icon>(icon).color, TolbaColors.primary);
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
