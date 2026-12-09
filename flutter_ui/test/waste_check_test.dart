import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/waste_check.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/waste_check_section.dart';

WasteCheckVm scanOf(List<int> blank, {bool complete = true, int scanned = 0}) =>
    WasteCheckVm(
      ok: true,
      reason: 'OK',
      scanned: scanned,
      blankPages: blank,
      complete: complete,
      sourceId: 's1',
    );

void main() {
  group('compressPageRange', () {
    test('empty and single', () {
      expect(compressPageRange([]), '');
      expect(compressPageRange([4]), '4');
    });
    test('runs and gaps, unsorted with duplicates', () {
      expect(compressPageRange([8, 1, 2, 6, 7, 10, 2]), '1-2,6-8,10');
    });
  });

  group('WasteCheckVm.fromMap', () {
    test('null and failure give nothing to offer', () {
      expect(WasteCheckVm.fromMap(null).ok, false);
      final f = WasteCheckVm.fromMap({'ok': false, 'reason': 'SCAN_FAILED'});
      expect(f.ok, false);
      expect(f.reason, 'SCAN_FAILED');
      expect(f.blankPages, isEmpty);
    });
    test('drops zero, negative, non-number, duplicates; sorts', () {
      final v = WasteCheckVm.fromMap({
        'ok': true,
        'reason': 'OK',
        'scanned': 10,
        'blankPages': [5, 3, 3, 0, -2, 'x', 4.0],
        'sourceId': 'abc',
      });
      expect(v.blankPages, [3, 4, 5]);
      expect(v.complete, true);
      expect(v.sourceId, 'abc');
    });
    test('complete false is kept', () {
      expect(WasteCheckVm.fromMap({'ok': true, 'complete': false}).complete,
          false);
    });
  });

  group('WasteCheckPlan', () {
    test('47-page file, blanks 3-5 and 9: range and paper numbers', () {
      final p = WasteCheckPlan.build(
        scan: scanOf([3, 4, 5, 9]),
        totalPages: 47,
        selectedPages: const [],
        copies: 1,
        duplex: false,
      );
      expect(p.hasFindings, true);
      expect(p.keptRange, '1-2,6-8,10-47');
      expect(p.sheetsSaved, 4);
      expect(p.currentPages.length, 47);
    });
    test('duplex and copies are counted in sheets', () {
      final p = WasteCheckPlan.build(
        scan: scanOf([2, 3, 4, 5]),
        totalPages: 10,
        selectedPages: const [],
        copies: 3,
        duplex: true,
      );
      // 10 pages = 5 sheets, 6 pages = 3 sheets, saved 2 per copy, 3 copies.
      expect(p.sheetsSaved, 6);
    });
    test('duplex can save zero sheets, never negative', () {
      final p = WasteCheckPlan.build(
        scan: scanOf([4]),
        totalPages: 4,
        selectedPages: const [],
        copies: 1,
        duplex: true,
      );
      expect(p.sheetsSaved, 0);
    });
    test('only blanks inside the current selection count', () {
      final p = WasteCheckPlan.build(
        scan: scanOf([2, 9]),
        totalPages: 10,
        selectedPages: const [1, 2, 3],
        copies: 1,
        duplex: false,
      );
      expect(p.blankPages, [2]);
      expect(p.keptRange, '1,3');
    });
    test('all pages blank: finding shown but exclusion not offered', () {
      final p = WasteCheckPlan.build(
        scan: scanOf([1, 2]),
        totalPages: 2,
        selectedPages: const [],
        copies: 1,
        duplex: false,
      );
      expect(p.hasFindings, true);
      expect(p.canExclude, false);
    });
    test('no blanks, failed scan, unknown page count: empty', () {
      expect(
          WasteCheckPlan.build(
                  scan: scanOf([]),
                  totalPages: 5,
                  selectedPages: const [],
                  copies: 1,
                  duplex: false)
              .hasFindings,
          false);
      expect(
          WasteCheckPlan.build(
                  scan: WasteCheckVm.none,
                  totalPages: 5,
                  selectedPages: const [],
                  copies: 1,
                  duplex: false)
              .hasFindings,
          false);
      expect(
          WasteCheckPlan.build(
                  scan: scanOf([1]),
                  totalPages: 0,
                  selectedPages: const [],
                  copies: 1,
                  duplex: false)
              .hasFindings,
          false);
    });

    // Kept, not dropped: the getter is still in the model, and a patch that
    // removes the only test pinning a live getter removes cover for it.
    //
    // What it proves: WasteCheckPlan.inkIsEstimate exists and answers true.
    // What it does not prove: that the ink saving is honest, or that anything
    // reads the getter at all. It would stay green with every guard around the
    // saving deleted. The row-24 test below carries the real property - the ink
    // line is labelled an estimate and carries no number - so this test is not
    // a witness for any row and no row should cite it.
    test('ink is only ever an estimate', () {
      expect(WasteCheckPlan.empty.inkIsEstimate, true);
    });
  });

  group('WasteCheckSection', () {
    final applied = <String>[];

    Widget host({
      WasteCheckVm? scan,
      bool supported = true,
      String range = 'All',
      String key = 'doc1',
      int copies = 1,
      Future<WasteCheckVm> Function()? detect,
    }) {
      return MaterialApp(
        home: Scaffold(
          body: WasteCheckSection(
            sourceKey: key,
            totalPages: 47,
            selectedPages: const [],
            pageRange: range,
            pageSelectionSupported: supported,
            copies: copies,
            duplex: false,
            detect: detect ?? () async => scan ?? scanOf([3, 4, 5, 9]),
            applyRange: (r) async => applied.add(r),
          ),
        ),
      );
    }

    setUp(applied.clear);

    testWidgets('offers, never applies on its own', (tester) async {
      await tester.pumpWidget(host());
      await tester.pumpAndSettle();
      expect(find.text('4 من 47 صفحة تبدو فاضية'), findsOneWidget);
      expect(find.text('استبعادها يوفّر 4 ورقة.'), findsOneWidget);
      expect(find.text('توفير الحبر تقديري فقط.'), findsOneWidget);
      // One alert, not a stack of them: the finding is a single card.
      expect(find.byType(Card), findsOneWidget);
      expect(applied, isEmpty);
    });

    // Row 24: the saving the user reads is a paper figure worked out from the
    // job, and the ink remark is a label with no number in it. Changing the
    // copies has to change the paper figure, otherwise the sentence is copy
    // that happens to match one test.
    testWidgets('row 24: paper is a computed number, ink carries none',
        (tester) async {
      await tester.pumpWidget(host());
      await tester.pumpAndSettle();
      expect(find.text('استبعادها يوفّر 4 ورقة.'), findsOneWidget);

      await tester.pumpWidget(host(copies: 3));
      await tester.pumpAndSettle();
      expect(find.text('استبعادها يوفّر 12 ورقة.'), findsOneWidget);

      final ink = tester.widget<Text>(find.text('توفير الحبر تقديري فقط.'));
      expect(RegExp(r'[0-9]').hasMatch(ink.data!), isFalse,
          reason: 'ink saving is labelled an estimate, never given a number');
    });

    testWidgets('exclude sends the kept range, undo restores the old one',
        (tester) async {
      await tester.pumpWidget(host(range: '1-20'));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('waste-exclude')));
      await tester.pumpAndSettle();
      expect(applied, ['1-2,6-8,10-47']);
      expect(find.text('تم استبعاد 4 صفحة فاضية'), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('waste-restore')));
      await tester.pumpAndSettle();
      expect(applied.last, '1-20');
      expect(find.byKey(const ValueKey('waste-exclude')), findsOneWidget);
    });

    testWidgets('Keep all hides the card and sends nothing', (tester) async {
      await tester.pumpWidget(host());
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('waste-keep')));
      await tester.pumpAndSettle();
      expect(find.byType(Card), findsNothing);
      expect(applied, isEmpty);
    });

    testWidgets('nothing shown without findings, support, or on failure',
        (tester) async {
      await tester.pumpWidget(host(scan: scanOf([])));
      await tester.pumpAndSettle();
      expect(find.byType(Card), findsNothing);

      await tester.pumpWidget(host(supported: false));
      await tester.pumpAndSettle();
      expect(find.byType(Card), findsNothing);

      await tester.pumpWidget(host(detect: () async => throw StateError('x')));
      await tester.pumpAndSettle();
      expect(find.byType(Card), findsNothing);
    });

    testWidgets('a scan cut short says so', (tester) async {
      await tester.pumpWidget(
          host(scan: scanOf([3], complete: false, scanned: 30)));
      await tester.pumpAndSettle();
      expect(find.text('الفحص شمل أول 30 صفحة فقط.'), findsOneWidget);
    });

    testWidgets('a new document is scanned again and dismissal resets',
        (tester) async {
      var calls = 0;
      Future<WasteCheckVm> detect() async {
        calls++;
        return scanOf([3, 4]);
      }

      await tester.pumpWidget(host(detect: detect));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey('waste-keep')));
      await tester.pumpAndSettle();
      expect(find.byType(Card), findsNothing);
      await tester.pumpWidget(host(detect: detect, key: 'doc2'));
      await tester.pumpAndSettle();
      expect(calls, 2);
      expect(find.byType(Card), findsOneWidget);
    });

    testWidgets('buttons meet the 48dp target', (tester) async {
      await tester.pumpWidget(host());
      await tester.pumpAndSettle();
      final size = tester.getSize(find.byKey(const ValueKey('waste-exclude')));
      expect(size.height >= 48 && size.width >= 48, true);
    });
  });
}
