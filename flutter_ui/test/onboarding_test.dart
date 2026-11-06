import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/onboarding_screen.dart';

/// Onboarding tests — 5 pages, dot state, directional prev/next, skip.
/// FIXTURE NOTE: the pages fixture is the real const [onboardingPages] model
/// list (ids + icons only); all strings come from the arb files.
void main() {
  Widget harness({required VoidCallback onDone}) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: TolbaOnboardingScreen(pages: onboardingPages, onDone: onDone),
    );
  }

  // Dot width includes its 4px horizontal margins (32px active + 8, 8px
  // inactive + 8).
  double dotWidth(WidgetTester tester, int index) =>
      tester.getSize(find.byKey(Key('onb-dot-$index'))).width;

  testWidgets('renders exactly five pages with five dots', (tester) async {
    var done = false;
    await tester.pumpWidget(harness(onDone: () => done = true));
    await tester.pumpAndSettle();

    for (var i = 0; i < 5; i++) {
      expect(find.byKey(Key('onb-dot-$i')), findsOneWidget);
    }
    expect(find.byKey(Key('onb-dot-5')), findsNothing);
    // First localized page title (discover).
    expect(find.text('اكتشف الطابعات'), findsOneWidget);
    expect(done, isFalse);
  });

  testWidgets('first dot active, next advances dot state and reveals prev',
      (tester) async {
    await tester.pumpWidget(harness(onDone: () {}));
    await tester.pumpAndSettle();

    expect(dotWidth(tester, 0), 40);
    expect(dotWidth(tester, 1), 16);
    expect(find.byKey(const Key('onb-prev')), findsNothing); // no prev on page 1

    await tester.tap(find.byKey(const Key('onb-next')));
    await tester.pumpAndSettle();

    expect(dotWidth(tester, 0), 16);
    expect(dotWidth(tester, 1), 40);
    expect(find.byKey(const Key('onb-prev')), findsOneWidget);

    // Directional back returns to page 1.
    await tester.tap(find.byKey(const Key('onb-prev')));
    await tester.pumpAndSettle();
    expect(dotWidth(tester, 0), 40);
    expect(dotWidth(tester, 1), 16);
    expect(find.byKey(const Key('onb-prev')), findsNothing);
  });

  testWidgets('last page button finishes onboarding', (tester) async {
    var done = false;
    await tester.pumpWidget(harness(onDone: () => done = true));
    await tester.pumpAndSettle();

    for (var i = 0; i < 4; i++) {
      await tester.tap(find.byKey(const Key('onb-next')));
      await tester.pumpAndSettle();
    }

    // Fifth page shows the jobs title and the finish label.
    expect(find.text('أدر مهام الطباعة'), findsOneWidget);
    expect(find.text('لنبدأ الآن'), findsOneWidget);

    await tester.tap(find.byKey(const Key('onb-next')));
    expect(done, isTrue);
  });

  testWidgets('skip finishes onboarding from any page', (tester) async {
    var done = false;
    await tester.pumpWidget(harness(onDone: () => done = true));
    await tester.pumpAndSettle();

    await tester.tap(find.byKey(const Key('onb-skip')));
    expect(done, isTrue);
  });
}
