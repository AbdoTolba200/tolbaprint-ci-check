import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_plan_record.dart';
import 'package:tolbaprint_flutter_ui/src/models/waste_check.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart'
    show confirmSheetsEstimate;
import 'package:tolbaprint_flutter_ui/src/widgets/print_plan_section.dart';

Map<String, dynamic> rec(Map<String, dynamic> needs, {String id = 'a'}) => {
      'id': id,
      'printerName': 'HP',
      'createdAt': 5,
      'needsJson': jsonEncode(needs),
    };

void main() {
  test('row 25: exclusion is read from the recorded needs', () {
    final p = PrintPlanRecordVm.fromMap(rec(
        {'pages': 47, 'selectedPages': 16, 'copies': 2, 'wantsDuplex': true}));
    expect(p.excludedPages, 31);
    expect(p.hasExclusion, isTrue);
    // 47 pages is 24 sheets and 16 kept is 8, so 16 are saved per copy and 32
    // for two copies. The number this line used to assert, 30, came from
    // halving the 31 excluded pages, which is a sheet short on a two-sided job.
    expect(p.sheetsSaved, 32);
  });

  // Row 25 pins the figure to the confirm screen's own answer rather than to a
  // number someone typed. The two screens ask one question about one job, so
  // every fixture - odd and even exclusions, one-sided and two-sided, one copy
  // and several - has to give the same answer in both places.
  test('row 25: the saved-plan figure equals what the waste card computes', () {
    var compared = 0;
    for (final total in [3, 10, 47, 48]) {
      for (final excluded in [1, 2, 3, 31]) {
        final kept = total - excluded;
        if (kept < 1) continue;
        for (final copies in [1, 2, 3]) {
          for (final duplex in [false, true]) {
            final record = PrintPlanRecordVm.fromMap(rec({
              'pages': total,
              'selectedPages': kept,
              'copies': copies,
              'wantsDuplex': duplex,
            }));
            final card = WasteCheckPlan.build(
              scan: WasteCheckVm(
                ok: true,
                reason: 'OK',
                scanned: total,
                blankPages: [for (var i = 0; i < excluded; i++) kept + 1 + i],
                complete: true,
                sourceId: 's1',
              ),
              totalPages: total,
              selectedPages: const [],
              copies: copies,
              duplex: duplex,
            );
            expect(record.sheetsSaved, card.sheetsSaved,
                reason: 'saved-plan line against waste card: total $total, '
                    'excluded $excluded, copies $copies, duplex $duplex');
            // The third figure the user reads: the confirm screen's own
            // "estimated sheets" for the job that is about to print.
            expect(
                confirmSheetsEstimate(
                    pages: kept, copies: copies, duplex: duplex),
                sheetsFor(pages: kept, copies: copies, duplex: duplex),
                reason: 'confirm screen estimate: total $total, excluded '
                    '$excluded, copies $copies, duplex $duplex');
            compared++;
          }
        }
      }
    }
    expect(compared, greaterThan(0), reason: 'the fixtures have to run');
    // The confirm figure is two-sided aware: 47 pages at two copies is 48
    // sheets, not 94. A screen that multiplied copies by pages would fail here.
    expect(confirmSheetsEstimate(pages: 47, copies: 2, duplex: true), 48);
    expect(confirmSheetsEstimate(pages: 47, copies: 2, duplex: false), 94);
    expect(confirmSheetsEstimate(pages: 0, copies: 2, duplex: false), isNull);
  });
  test('row 25: nothing is invented when the record lacks counts', () {
    final p = PrintPlanRecordVm.fromMap(rec({'pages': 10, 'copies': 1}));
    expect(p.excludedPages, isNull);
    expect(p.hasExclusion, isFalse);
    expect(p.sheetsSaved, isNull);
    expect(PrintPlanRecordVm.fromMap({'needsJson': 'not json'}).totalPages, isNull);
  });
  test('row 25: kept above total or zero is ignored', () {
    expect(PrintPlanRecordVm.fromMap(rec({'pages': 5, 'selectedPages': 9})).excludedPages, isNull);
    expect(PrintPlanRecordVm.fromMap(rec({'pages': 5, 'selectedPages': 0})).excludedPages, isNull);
  });
  test('row 25: reply parsing needs ok true', () {
    expect(PrintPlanRecordVm.listFromReply({'ok': false, 'items': []}), isEmpty);
    expect(PrintPlanRecordVm.listFromReply(null), isEmpty);
    expect(
        PrintPlanRecordVm.listFromReply({'ok': true, 'items': [rec({'pages': 4, 'selectedPages': 2})]}).length,
        1);
  });
  testWidgets('row 25: section shows the Arabic decision line', (t) async {
    final plans = [PrintPlanRecordVm.fromMap(rec({'pages': 47, 'selectedPages': 16}))];
    await t.pumpWidget(MaterialApp(home: Scaffold(body: PrintPlanSection(plans: plans))));
    expect(find.textContaining('طُبعت 16 من 47'), findsOneWidget);
    expect(find.textContaining('استُبعدت 31'), findsOneWidget);
  });
  testWidgets('row 25: section hides when nothing was excluded', (t) async {
    final plans = [PrintPlanRecordVm.fromMap(rec({'pages': 4, 'selectedPages': 4}))];
    await t.pumpWidget(MaterialApp(home: Scaffold(body: PrintPlanSection(plans: plans))));
    expect(find.byType(Card), findsNothing);
  });
}
