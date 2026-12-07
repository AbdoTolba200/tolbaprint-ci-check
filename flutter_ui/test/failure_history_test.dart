import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/failure_reroute.dart';
import 'package:tolbaprint_flutter_ui/src/models/history_query.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/failure_reroute_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';

Widget wrap(Widget c) =>
    MaterialApp(home: Scaffold(body: SingleChildScrollView(child: c)));

PageOutcomes out() =>
    PageOutcomes(total: 10, confirmed: [1, 2, 3], unconfirmed: [4, 5]);

HistoryEntry he(String id, String doc, String printer, HistoryResult r,
        DateTime at,
        {String type = 'pdf'}) =>
    HistoryEntry(
        id: id,
        documentName: doc,
        printerName: printer,
        docType: type,
        result: r,
        at: at);

void main() {
  test('row 46: three parts add up, notSent is the rest', () {
    final s = FailureSummary(out());
    expect([s.confirmedCount, s.unconfirmedCount, s.notSentCount], [3, 2, 5]);
    expect(s.canReroute, isTrue);
    expect(FailureSummary(PageOutcomes(total: 3, confirmed: [1, 2, 3])).canReroute,
        isFalse);
  });

  test('row 46: a page cannot be confirmed and unconfirmed at once', () {
    final o = PageOutcomes(total: 4, confirmed: [1, 2], unconfirmed: [2, 3, 9]);
    expect(o.unconfirmed, {3});
    expect(o.confirmed, {1, 2});
  });

  test('row 48/50: reroute never includes confirmed, holds back unconfirmed',
      () {
    final p = ReroutePlan.build(out());
    expect(p.pages, [6, 7, 8, 9, 10]);
    expect(p.unconfirmedHeldBack, 2);
    expect(p.range, '6-10');
  });

  test('row 48: unconfirmed pages only go with explicit consent', () {
    final p = ReroutePlan.build(out(), resendUnconfirmed: true);
    expect(p.pages, [4, 5, 6, 7, 8, 9, 10]);
    expect(p.pages.any((x) => {1, 2, 3}.contains(x)), isFalse);
    expect(p.unconfirmedIncluded, 2);
  });

  test('row 47: diff lists real differences and marks silence as unknown', () {
    const needs = PlanNeeds(paper: 'A4', color: true, duplex: true);
    final d = diffPlan(needs,
        const PrinterTraits(papers: {'Letter'}, color: false, duplex: null));
    expect(d.map((e) => '${e.kind.name}:${e.level.name}'),
        ['paper:differs', 'color:differs', 'duplex:unknown']);
    expect(
        diffPlan(needs,
            const PrinterTraits(papers: {'A4'}, color: true, duplex: true)),
        isEmpty);
  });

  test('row 50: provenance says who printed what and who decided', () {
    final o = out();
    final plan = ReroutePlan.build(o);
    final at = DateTime(2026, 12, 4, 12);
    final log = provenanceFor(
        outcomes: o,
        plan: plan,
        originalPrinter: 'A',
        alternativePrinter: 'B',
        at: at);
    expect(log.map((e) => '${e.pages}@${e.printerName}:${e.decision}'), [
      '1-3@A:confirmed_original',
      '4-5@A:held_back',
      '6-10@B:sent_alternative',
    ]);
    final log2 = provenanceFor(
        outcomes: o,
        plan: ReroutePlan.build(o, resendUnconfirmed: true),
        originalPrinter: 'A',
        alternativePrinter: 'B',
        at: at);
    expect(log2.last.decision, 'unconfirmed_resent_with_consent');
    expect(log2.any((e) => e.decision == 'held_back'), isFalse);
  });

  test('row 66: filters by printer, type, result and date', () {
    final all = [
      he('1', 'a', 'P1', HistoryResult.confirmed, DateTime(2026, 12, 1, 9)),
      he('2', 'b', 'P2', HistoryResult.failed, DateTime(2026, 12, 2, 9)),
      he('3', 'c', 'P1', HistoryResult.failed, DateTime(2026, 12, 3, 9),
          type: 'docx'),
    ];
    ids(HistoryFilter f) => applyFilter(all, f).map((e) => e.id).toList();
    expect(ids(const HistoryFilter()), ['3', '2', '1']);
    expect(ids(const HistoryFilter(printer: 'P1')), ['3', '1']);
    expect(ids(const HistoryFilter(docType: 'DOCX')), ['3']);
    expect(ids(const HistoryFilter(result: HistoryResult.failed)), ['3', '2']);
    expect(
        ids(HistoryFilter(
            from: DateTime(2026, 12, 2), to: DateTime(2026, 12, 2, 23))),
        ['2']);
    expect(ids(const HistoryFilter(text: 'B')), ['2']);
  });

  test('row 65: similar jobs group, results stay honest', () {
    final day = DateTime(2026, 12, 4);
    final list = applyFilter([
      he('1', 'cv', 'P1', HistoryResult.confirmed, day.add(const Duration(hours: 9))),
      he('2', 'cv', 'P1', HistoryResult.failed, day.add(const Duration(hours: 10))),
      he('3', 'cv', 'P2', HistoryResult.confirmed, day.add(const Duration(hours: 11))),
    ], const HistoryFilter());
    final g = groupSimilar(list);
    expect(g.length, 2);
    final p1 = g.firstWhere((x) => x.latest.printerName == 'P1');
    expect(p1.count, 2);
    expect(p1.hasMixedResults, isTrue);
    expect(p1.latest.id, '2');
  });

  test('row 67: reprint re-check never treats unknown as ready', () {
    expect(checkReprint(const PrinterNow(exists: false, online: true, supportsDocType: true)),
        ReprintVerdict.printerGone);
    expect(checkReprint(const PrinterNow(exists: true, online: false, supportsDocType: true)),
        ReprintVerdict.offline);
    expect(checkReprint(const PrinterNow(exists: true, online: true, supportsDocType: false)),
        ReprintVerdict.unsupported);
    expect(checkReprint(const PrinterNow(exists: true, online: null, supportsDocType: true)),
        ReprintVerdict.unknown);
    expect(checkReprint(const PrinterNow(exists: true, online: true, supportsDocType: true)),
        ReprintVerdict.ready);
  });

  testWidgets('row 46/49: card shows three counts, reason and diagnostics link',
      (t) async {
    // 50.46 counts and not page sets: JobCheckpointJournal.kt:48-51 says the app is never told which
    // pages printed, so the card is fed the three bucket sizes and the button hands back consent only.
    bool? got;
    var opened = false;
    await t.pumpWidget(wrap(FailureRerouteCard(
        localeName: 'ar',
        counts: const FailureCounts(confirmed: 3, unconfirmed: 2, notSent: 5),
        reason: 'الطابعة غير متصلة بالشبكة.',
        diffs: diffPlan(const PlanNeeds(duplex: true),
            const PrinterTraits(duplex: false)),
        onOpenDiagnostics: () => opened = true,
        onReroute: (resend) => got = resend)));
    expect(find.text('تأكدت طباعة 3 صفحة'), findsOneWidget);
    expect(find.textContaining('لم يتأكد 2 صفحة'), findsOneWidget);
    expect(find.text('لم تُرسل 5 صفحة'), findsOneWidget);
    expect(find.text('الطابعة غير متصلة بالشبكة.'), findsOneWidget);
    expect(find.text('الطابعة البديلة لا تطبع على الوجهين'), findsOneWidget);
    await t.tap(find.byKey(const Key('failure-diagnostics')));
    expect(opened, isTrue);
    await t.tap(find.byKey(const Key('failure-reroute-button')));
    expect(got, isFalse);
  });

  testWidgets('row 48: ticking resend reports consent to resending the unconfirmed pages',
      (t) async {
    bool? got;
    await t.pumpWidget(wrap(FailureRerouteCard(
        localeName: 'ar',
        counts: const FailureCounts(confirmed: 3, unconfirmed: 2, notSent: 5),
        reason: 'x',
        diffs: const [],
        onReroute: (resend) => got = resend)));
    expect(find.textContaining('قد تُطبع مرتين'), findsOneWidget);
    await t.tap(find.byKey(const Key('failure-resend-unconfirmed')));
    await t.pump();
    await t.tap(find.byKey(const Key('failure-reroute-button')));
    expect(got, isTrue);
  });

  testWidgets('row 68: unconfirmed job is labelled, not success or failure',
      (t) async {
    final g = HistoryGroup([
      he('1', 'cv', 'P1', HistoryResult.unconfirmed, DateTime(2026, 12, 4))
    ]);
    await t.pumpWidget(wrap(HistoryGroupTile(
        group: g,
        localeName: 'ar',
        recheck: (_) async =>
            const PrinterNow(exists: true, online: true, supportsDocType: true),
        onReprint: (_) {})));
    expect(find.textContaining('غير مؤكدة'), findsOneWidget);
    expect(find.text('تأكدت الطباعة'), findsNothing);
    expect(find.text('فشلت'), findsNothing);
  });

  testWidgets('row 76: a history card reads as one item with the result', (t) async {
    final h = t.ensureSemantics();
    final g = HistoryGroup(
        [he('1', 'cv', 'P1', HistoryResult.confirmed, DateTime(2026, 12, 4))]);
    await t.pumpWidget(wrap(HistoryGroupTile(
        group: g,
        localeName: 'ar',
        recheck: (_) async =>
            const PrinterNow(exists: true, online: true, supportsDocType: true),
        onReprint: (_) {})));
    final node = t.getSemantics(find.byKey(const Key('history-group-semantics')));
    expect(node.label, contains('cv'));
    expect(node.label, contains('P1'));
    expect(node.label, contains('تأكدت الطباعة'));
    h.dispose();
  });

  testWidgets('row 67/69: one tap reprints after a ready re-check', (t) async {
    HistoryEntry? printed;
    final g = HistoryGroup(
        [he('1', 'cv', 'P1', HistoryResult.confirmed, DateTime(2026, 12, 4))]);
    await t.pumpWidget(wrap(HistoryGroupTile(
        group: g,
        localeName: 'ar',
        recheck: (_) async =>
            const PrinterNow(exists: true, online: true, supportsDocType: true),
        onReprint: (e) => printed = e)));
    await t.tap(find.byKey(const Key('history-reprint')));
    await t.pump();
    expect(printed?.id, '1');
  });

  testWidgets('row 67: offline printer blocks the reprint with a reason',
      (t) async {
    HistoryEntry? printed;
    final g = HistoryGroup(
        [he('1', 'cv', 'P1', HistoryResult.confirmed, DateTime(2026, 12, 4))]);
    await t.pumpWidget(wrap(HistoryGroupTile(
        group: g,
        localeName: 'ar',
        recheck: (_) async =>
            const PrinterNow(exists: true, online: false, supportsDocType: true),
        onReprint: (e) => printed = e)));
    await t.tap(find.byKey(const Key('history-reprint')));
    await t.pump();
    expect(printed, isNull);
    expect(find.text('الطابعة غير متصلة الآن'), findsOneWidget);
  });

  testWidgets('row 66: filter bar reports a changed filter', (t) async {
    HistoryFilter? got;
    await t.pumpWidget(wrap(HistoryFilterBar(
        localeName: 'ar',
        filter: const HistoryFilter(),
        printers: const ['P1', 'P2'],
        docTypes: const ['pdf'],
        onChanged: (f) => got = f)));
    await t.tap(find.byKey(const Key('history-filter-printer')));
    await t.pumpAndSettle();
    await t.tap(find.text('P2').last);
    await t.pumpAndSettle();
    expect(got?.printer, 'P2');
    expect(got?.result, isNull);
  });
}
