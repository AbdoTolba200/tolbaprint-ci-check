import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_plan_record.dart';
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
    expect(p.sheetsSaved, 30);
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
