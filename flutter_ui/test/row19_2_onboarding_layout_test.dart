import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';

/// Device report: all five onboarding pages painted "BOTTOM OVERFLOWED BY 48 PIXELS" at 320x640
/// and the body text was not visible. A layout overflow is a FlutterError, so any overflow fails
/// these tests on every page, in both languages, with and without large text.
void main() {
  Future<void> walk(WidgetTester t, {required Size size, required String lang, double textScale = 1.0}) async {
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final errors = <String>[];
    final prev = FlutterError.onError;
    FlutterError.onError = (d) => errors.add(d.toString());
    await t.pumpWidget(MediaQuery(
      data: MediaQueryData(size: size, textScaler: TextScaler.linear(textScale)),
      child: MaterialApp(
        locale: Locale(lang),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: TolbaOnboardingScreen(pages: onboardingPages, onDone: () {}),
      ),
    ));
    await t.pumpAndSettle();
    for (var i = 0; i < onboardingPages.length; i++) {
      final l = AppLocalizations.of(t.element(find.byType(TolbaOnboardingScreen)));
      final body = [l.onbDiscoverBody, l.onbUnderstandBody, l.onbSuppliesBody, l.onbSettingsBody, l.onbJobsBody][i];
      // the body text exists in the tree for this page (reachable by scrolling when the screen is short)
      expect(find.text(body), findsOneWidget, reason: 'page ${i + 1} body missing');
      if (i < onboardingPages.length - 1) {
        await t.tap(find.byKey(const Key('onb-next')));
        await t.pumpAndSettle();
      }
    }
    FlutterError.onError = prev;
    expect(errors, isEmpty, reason: errors.join('\n---\n'));
  }

  testWidgets('Row19_2OnboardingHasNoOverflowOnAnyPageAt320x640Arabic', (t) => walk(t, size: const Size(320, 640), lang: 'ar'));
  testWidgets('Row19_2OnboardingHasNoOverflowOnAnyPageAt320x640English', (t) => walk(t, size: const Size(320, 640), lang: 'en'));
  testWidgets('Row19_2OnboardingHasNoOverflowAt320x568And200PercentText', (t) => walk(t, size: const Size(320, 568), lang: 'ar', textScale: 2.0));
}
