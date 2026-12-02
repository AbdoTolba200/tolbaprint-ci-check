import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_art.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_models.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_screen.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';

void main() {
  test('fault keys map to a guide; unknown keys get the overview, empty none', () {
    expect(guideForFault('PAPER_JAMMED')?.id, 'troubleshoot.generic.paper_jammed');
    expect(guideForFault('UNKNOWN')?.id, 'troubleshoot.generic.overview');
    expect(guideForFault('SOMETHING_NEW')?.id, 'troubleshoot.generic.overview');
    expect(guideForFault(''), isNull);
    // Every key a guide claims is a key the fault vocabulary knows.
    for (final g in kGuides) {
      for (final k in g.faultKeys) {
        expect(kKnownFaultKeys.contains(k), isTrue, reason: k);
      }
    }
  });

  test(
    'every guide has a title, non-empty steps and Arabic plus English text',
    () {
      expect(kGuideStringsNeedNativeReview, isTrue);
      for (final g in kGuides) {
        expect(g.steps, isNotEmpty);
        expect(gs('ar', g.titleKey), isNotEmpty);
        expect(gs('en', g.titleKey), isNotEmpty);
        for (final s in g.steps) {
          expect(gs('ar', s.textKey), isNotEmpty, reason: s.textKey);
          expect(gs('en', s.textKey), isNotEmpty, reason: s.textKey);
        }
      }
      for (final key in guideStringKeys) {
        expect(gs('ar', key), isNotEmpty, reason: key);
        expect(gs('en', key), isNotEmpty, reason: key);
        expect(
          gs('en', key).toLowerCase().contains(RegExp(r'\bai\b|assistant')),
          isFalse,
          reason: key,
        );
      }
    },
  );

  Widget harness(Widget child) => MaterialApp(home: child);

  testWidgets(
    'guide walks through every step with Back and Next, in Arabic RTL',
    (tester) async {
      final guide = guideForFault('PAPER_JAMMED')!;
      await tester.pumpWidget(
        harness(GuideScreen(guide: guide, languageCode: 'ar')),
      );
      expect(find.text(gs('ar', 'guide.jam.s1')), findsOneWidget);
      expect(find.byKey(const Key('guide-back')), findsNothing);
      expect(
        Directionality.of(tester.element(find.byKey(const Key('guide-text')))),
        TextDirection.rtl,
      );
      for (var i = 2; i <= guide.steps.length; i++) {
        await tester.tap(find.byKey(const Key('guide-next')));
        await tester.pump();
        expect(find.text(gs('ar', 'guide.jam.s$i')), findsOneWidget);
      }
      expect(find.text(gs('ar', 'guide.done')), findsOneWidget);
      expect(gs('ar', 'guide.done'), 'خلصت');
      await tester.tap(find.byKey(const Key('guide-back')));
      await tester.pump();
      expect(
        find.text(gs('ar', 'guide.jam.s${guide.steps.length - 1}')),
        findsOneWidget,
      );
    },
  );

  testWidgets(
    'every drawing paints without error, moving and with reduced motion',
    (tester) async {
      for (final art in GuideArt.values) {
        await tester.pumpWidget(harness(GuideArtView(art: art)));
        await tester.pump(const Duration(milliseconds: 700));
        expect(find.byKey(const Key('guide-art')), findsOneWidget);
        await tester.pumpWidget(
          MaterialApp(
            home: MediaQuery(
              data: const MediaQueryData(disableAnimations: true),
              child: GuideArtView(art: art, key: ValueKey('r-$art')),
            ),
          ),
        );
        await tester.pump();
        expect(tester.hasRunningAnimations, isFalse, reason: '$art');
      }
    },
  );
}
