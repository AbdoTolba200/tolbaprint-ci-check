// Spec 50.20 to 50.24 - the waste check card on the confirm screen.
//
// Each test asserts the sentence its row makes, on the real WasteCheckSection with the engine's
// answer injected (detect) and the page-range handoff recorded (applyRange):
//   50.20/21 the engine's blank-page answer becomes the card's own numbers
//   50.22    one dismissible card: "keep all" puts it away and nothing is applied
//   50.23    nothing is excluded without a tap, and the tap hands back the kept range
//   50.23    the Undo restores the range the user had before
//   50.24    paper is a computed number; ink is only ever labelled an estimate
//   50.21    an incomplete scan says how far it got and claims nothing beyond it
//
// 50.25 is deliberately not asserted here. Its sentence is that the page decision survives into the
// saved print plan, and the plan record's excluded count is computed today from two numbers that are
// always equal, so a real submit cannot produce a non-zero excluded count. Asserting it here would
// pass against this widget while the row stays false in the app. That half belongs to the plan
// record, not to this card.
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/waste_check.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/waste_check_section.dart';

void main() {
  WasteCheckVm scan({
    List<int> blanks = const [2, 3, 5],
    int scanned = 10,
    bool complete = true,
  }) =>
      WasteCheckVm(
        ok: true,
        reason: '',
        scanned: scanned,
        blankPages: blanks,
        complete: complete,
        sourceId: 'doc1',
      );

  Future<List<String>> pump(
    WidgetTester t, {
    required WasteCheckVm answer,
    int totalPages = 10,
    int copies = 1,
    bool duplex = false,
    bool pageSelectionSupported = true,
    List<int>? selectedPages,
  }) async {
    final ranges = <String>[];
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: WasteCheckSection(
          sourceKey: 'doc1|pdf',
          totalPages: totalPages,
          selectedPages: selectedPages ?? List<int>.generate(totalPages, (i) => i + 1),
          pageRange: 'All',
          pageSelectionSupported: pageSelectionSupported,
          copies: copies,
          duplex: duplex,
          localeName: 'ar',
          detect: () async => answer,
          applyRange: (r) async => ranges.add(r),
        ),
      ),
    ));
    await t.pumpAndSettle();
    return ranges;
  }

  testWidgets('row 20/21: the engine answer becomes the card numbers, and paper is a computed count',
      (t) async {
    // Ten pages two-sided is five sheets; the seven that stay are four sheets. One sheet saved.
    await pump(t, answer: scan(), duplex: true);

    expect(
      find.text(wasteText('ar', 'title', {'blank': '3', 'total': '10'})),
      findsOneWidget,
      reason: 'the card says three of ten, from the engine list, not a guess',
    );
    expect(
      find.text(wasteText('ar', 'paper', {'sheets': '1'})),
      findsOneWidget,
      reason: 'five sheets less four is one: the figure is computed from both ranges, not from the blanks',
    );
    expect(find.text(wasteText('ar', 'paper', {'sheets': '3'})), findsNothing,
        reason: 'the naive one-sheet-per-page figure must not appear');
    expect(find.byKey(const ValueKey('waste-exclude')), findsOneWidget);
  });

  testWidgets('row 22: one card, and "keep all" puts it away without applying anything',
      (t) async {
    final ranges = await pump(t, answer: scan());

    expect(find.text(wasteText('ar', 'title', {'blank': '3', 'total': '10'})),
        findsOneWidget);
    final keep = find.byKey(const ValueKey('waste-keep'));
    expect(keep, findsOneWidget);
    await t.ensureVisible(keep);
    await t.tap(keep);
    await t.pumpAndSettle();

    expect(find.byKey(const ValueKey('waste-keep')), findsNothing,
        reason: 'the card is gone after the dismiss');
    expect(ranges, isEmpty,
        reason: 'keeping all hands no range to the engine');
  });

  testWidgets('row 23: nothing is excluded until the tap, and the tap hands back the kept range',
      (t) async {
    final ranges = await pump(t, answer: scan());

    expect(ranges, isEmpty,
        reason: 'a scan that found blank pages must not change the range by itself');

    final exclude = find.byKey(const ValueKey('waste-exclude'));
    await t.ensureVisible(exclude);
    await t.tap(exclude);
    await t.pumpAndSettle();

    expect(ranges, ['1,4,6-10'],
        reason: 'pages 2, 3 and 5 are left out and the rest is handed to the engine');
    expect(find.text(wasteText('ar', 'done', {'blank': '3'})), findsOneWidget,
        reason: 'after the tap the card says what was left out');
  });

  testWidgets('row 23: the Undo restores the range the user had', (t) async {
    final ranges = await pump(t, answer: scan());
    final exclude = find.byKey(const ValueKey('waste-exclude'));
    await t.ensureVisible(exclude);
    await t.tap(exclude);
    await t.pumpAndSettle();

    final restore = find.byKey(const ValueKey('waste-restore'));
    expect(restore, findsOneWidget,
        reason: 'excluded pages stay recoverable before confirm');
    await t.ensureVisible(restore);
    await t.tap(restore);
    await t.pumpAndSettle();

    expect(ranges, ['1,4,6-10', 'All'],
        reason: 'the undo hands back exactly the range the screen started with');
    expect(find.text(wasteText('ar', 'title', {'blank': '3', 'total': '10'})),
        findsOneWidget,
        reason: 'the offer comes back, so the user can exclude again');
  });

  testWidgets('row 24: ink is labelled an estimate and never given a number', (t) async {
    await pump(t, answer: scan());

    expect(find.text(wasteText('ar', 'ink')), findsOneWidget);
    // The ink line has no figure in it: the row forbids an ink number.
    expect(find.textContaining(RegExp(r'توفير الحبر \d')), findsNothing);
    expect(find.textContaining(RegExp(r'Ink saving \d')), findsNothing);
  });

  testWidgets('row 21: an incomplete scan says how far it got and claims no more',
      (t) async {
    await pump(t, answer: scan(blanks: [2, 3], scanned: 4, complete: false));

    expect(find.text(wasteText('ar', 'partial', {'scanned': '4'})), findsOneWidget,
        reason: 'the card says only the first four pages were checked');
    expect(
      find.text(wasteText('ar', 'title', {'blank': '2', 'total': '10'})),
      findsOneWidget,
      reason: 'it reports the two it found and does not pretend the other six are clean',
    );
  });
}
