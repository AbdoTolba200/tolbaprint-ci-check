import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// The description under each onboarding title must be fully visible, not cut
/// by the pager dots. The check compares the rendered text box with the visible
/// box of its page, on all five pages, in English and Arabic. 320x560 is the
/// phone's 320x640 less the system bars and the host action bar seen on the device.
void main() {
  Future<void> pump(WidgetTester t, String lang, Size size) async {
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      theme: buildTolbaTheme(Brightness.light),
      home: TolbaOnboardingScreen(pages: onboardingPages, onDone: () {}),
    ));
    await t.pumpAndSettle();
  }

  for (final size in const [Size(320, 640), Size(320, 560)]) {
    for (final lang in ['en', 'ar']) {
      testWidgets('OnboardingDescriptionIsNotClippedOnAnyPage_${size.width.toInt()}x${size.height.toInt()}_$lang', (t) async {
        await pump(t, lang, size);
        for (var i = 0; i < onboardingPages.length; i++) {
          final id = onboardingPages[i].id;
          final page = t.getRect(find.byKey(ValueKey<String>(id)));
          final title = t.getRect(find.byKey(const Key('onb-title')));
          final body = t.getRect(find.byKey(const Key('onb-body')));
          final dots = t.getRect(find.byKey(Key('onb-dot-$i')));
          final next = t.getRect(find.byKey(const Key('onb-next')));
          // Title and the whole description sit inside the visible page box, with no scrolling.
          expect(title.top, greaterThanOrEqualTo(page.top - 0.5), reason: 'title top, page $id');
          expect(body.bottom, lessThanOrEqualTo(page.bottom + 0.5), reason: 'description bottom, page $id');
          // The description ends above the dots, and the dots above the button.
          expect(body.bottom, lessThanOrEqualTo(dots.top + 0.5), reason: 'description over dots, page $id');
          expect(dots.bottom, lessThanOrEqualTo(next.top + 0.5), reason: 'dots over button, page $id');
          // The rendered text is its full height (not a one-line box inside a cut parent).
          expect(body.height, greaterThan(40), reason: 'description has its lines, page $id');
          expect(t.takeException(), isNull, reason: 'page $id');
          // The text keeps the theme size: nothing is shrunk to fit.
          if (i < onboardingPages.length - 1) {
            await t.tap(find.byKey(const Key('onb-next')));
            await t.pumpAndSettle();
          }
        }
      });
    }
  }

  testWidgets('OnboardingTextStaysFullSizeOnAShortScreen', (t) async {
    await pump(t, 'en', const Size(320, 560));
    final small = t.widget<Text>(find.byKey(const Key('onb-body'))).style!.fontSize!;
    await pump(t, 'en', const Size(411, 914));
    final tall = t.widget<Text>(find.byKey(const Key('onb-body'))).style!.fontSize!;
    expect(small, tall);
  });
}
