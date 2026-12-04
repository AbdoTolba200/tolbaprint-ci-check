import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Onboarding layout: page 1 must fit a 320x640 screen, and a large text scale
/// must not overflow it either. Nothing may be shrunk to hide the problem, so
/// the title keeps its theme size.
void main() {
  Future<void> pump(
    WidgetTester t, {
    required String lang,
    double textScale = 1.0,
    Size size = const Size(320, 640),
  }) async {
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      theme: buildTolbaTheme(Brightness.light),
      home: Builder(
        builder: (context) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
          child: TolbaOnboardingScreen(pages: onboardingPages, onDone: () {}),
        ),
      ),
    ));
    await t.pumpAndSettle();
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('OnboardingPage1HasNoLayoutExceptionAt320x640_$lang', (t) async {
      await pump(t, lang: lang);
      expect(t.takeException(), isNull);
      final l = AppLocalizations.of(t.element(find.byType(TolbaOnboardingScreen)));
      expect(find.text(l.onbDiscoverTitle), findsOneWidget);
      expect(find.text(l.onbDiscoverBody), findsOneWidget);
      // The page is reachable: the primary action is on screen.
      expect(find.byKey(const Key('onb-next')), findsOneWidget);
    });

    testWidgets('OnboardingPage1HasNoLayoutExceptionAt320x640AndLargeText_$lang', (t) async {
      await pump(t, lang: lang, textScale: 2.0);
      expect(t.takeException(), isNull);
    });
  }

  testWidgets('OnboardingPage1ScrollsInsteadOfOverflowingOnAShortScreen', (t) async {
    await pump(t, lang: 'en', size: const Size(320, 480));
    expect(t.takeException(), isNull);
  });

  testWidgets('OnboardingPage1IsUnchangedOnATallScreen', (t) async {
    await pump(t, lang: 'en', size: const Size(411, 914));
    expect(t.takeException(), isNull);
    final l = AppLocalizations.of(t.element(find.byType(TolbaOnboardingScreen)));
    expect(find.text(l.onbDiscoverTitle), findsOneWidget);
  });

  testWidgets('OnboardingPage1TitleKeepsItsThemeTextSize', (t) async {
    await pump(t, lang: 'en');
    final ctx = t.element(find.byType(TolbaOnboardingScreen));
    final l = AppLocalizations.of(ctx);
    final title = t.widget<Text>(find.text(l.onbDiscoverTitle));
    final headlineSize = Theme.of(ctx).textTheme.headlineMedium?.fontSize;
    expect(headlineSize, isNotNull);
    expect(title.style?.fontSize, headlineSize);
  });
}
