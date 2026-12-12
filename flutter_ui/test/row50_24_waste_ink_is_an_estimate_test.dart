import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/waste_check.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/waste_check_section.dart';

/// Row 50.24: the ink saving is an estimate and is shown as one, while the paper saving is a computed number and is
/// shown as a fact.
///
/// The card is where the promise could creep in: the ink line has no number at all, and the paper line's number is the
/// plan's own `sheetsSaved`, computed from the pages the engine called blank. So this asserts three things, in both
/// languages: the ink line is marked as an estimate, it carries no number, and the paper line carries the computed one
/// and is not marked as an estimate.
void main() {
  final scan = WasteCheckVm.fromMap(<String, dynamic>{
    'ok': true,
    'scanned': 6,
    'blankPages': <int>[2, 5],
    'complete': true,
    'sourceId': 'doc1',
  });

  // The same plan the widget builds, so the expected numbers are the computed ones rather than literals.
  final plan = WasteCheckPlan.build(
    scan: scan,
    totalPages: 6,
    selectedPages: const <int>[],
    copies: 1,
    duplex: false,
  );

  Future<void> mount(WidgetTester t, String lang) async {
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: WasteCheckSection(
          sourceKey: 'doc1',
          totalPages: 6,
          selectedPages: const <int>[],
          pageRange: 'All',
          pageSelectionSupported: true,
          copies: 1,
          duplex: false,
          localeName: lang,
          detect: () async => scan,
          applyRange: (_) async {},
        ),
      ),
    ));
    await t.pumpAndSettle();
  }

  for (final lang in const ['ar', 'en']) {
    testWidgets('the ink line is an estimate and the paper line is a number ($lang)', (t) async {
      await mount(t, lang);
      final ink = wasteText(lang, 'ink');
      final paper = wasteText(lang, 'paper', {'sheets': '${plan.sheetsSaved}'});

      expect(find.text(ink), findsOneWidget, reason: 'the estimate line is missing');
      expect(find.text(paper), findsOneWidget, reason: 'the paper line is missing or not the computed one');

      // The estimate is marked as one, in the words of the table rather than a literal here.
      final marker = lang == 'ar' ? 'تقديري' : 'estimate';
      expect(ink.contains(marker), isTrue, reason: 'the ink line does not say it is an estimate: $ink');
      // And it promises no number: a figure there would be the promise the row is about.
      expect(RegExp(r'[0-9٠-٩]').hasMatch(ink), isFalse, reason: 'the ink line carries a number: $ink');

      // The paper line is a fact: the computed count, and not marked as an estimate.
      expect(plan.sheetsSaved, greaterThan(0), reason: 'this fixture has to save something to be a test');
      expect(paper.contains('${plan.sheetsSaved}'), isTrue);
      expect(paper.contains(marker), isFalse, reason: 'the paper line is marked as an estimate: $paper');
    });
  }

  test('the plan says which of the two is an estimate', () {
    // The model carries the distinction as well as the words, so a screen that only read one of them still cannot
    // present the ink saving as measured.
    expect(plan.inkIsEstimate, isTrue);
    expect(plan.sheetsSaved, greaterThan(0));
  });
}
