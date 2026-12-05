import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/recovery_plan.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/recovery_pages_view.dart';

/// Row 50.45, per-page half: the grouped view, the mixed-state rule and the evidence limit beside the counts.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
void main() {
  RecoveryUnitVm unit(int copy, int page) => RecoveryUnitVm(
        copyIndex: copy,
        pageIndex: page,
        sequenceIndex: page,
        side: 1,
        stableKey: 'job:$copy:$page:1',
      );

  RecoveryPlanVm plan({
    List<RecoveryUnitVm> confirmed = const [],
    List<RecoveryUnitVm> unknown = const [],
    List<RecoveryUnitVm> toResend = const [],
    List<int> copiesUntouched = const [],
    String evidenceLevel = 'JOB',
  }) =>
      RecoveryPlanVm(
        jobId: 'job',
        targetPrinterId: 'prn-2',
        targetPrinterName: 'Printer 2',
        toResend: toResend,
        confirmed: confirmed,
        unknown: unknown,
        copiesCompleted: 0,
        copiesUntouched: copiesUntouched,
        duplicateRisk: false,
        needsUserApproval: true,
        autoContinueAllowed: false,
        orderPreserved: true,
        evidenceLevel: evidenceLevel,
        evidenceStale: false,
        mismatches: const [],
        reasons: const [],
        audit: const [],
        idempotencyKeys: const [],
      );

  Future<void> pump(WidgetTester tester, RecoveryPlanVm p, {bool arabic = true}) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: RecoveryPagesView(plan: p, arabic: arabic),
          ),
        ),
      ),
    );
  }

  String textOf(WidgetTester tester, String key) =>
      tester.widget<Text>(find.byKey(Key(key))).data ?? '';

  testWidgets('the counts stay the sentence the surface already showed', (tester) async {
    await pump(
      tester,
      plan(confirmed: [unit(0, 0)], unknown: [unit(0, 1), unit(0, 2)], toResend: [unit(0, 3), unit(0, 4), unit(0, 5)]),
      arabic: false,
    );
    expect(find.text('Confirmed: 1 · may have printed: 2 · safe to send: 3'), findsOneWidget);
  });

  testWidgets('the evidence limit sits directly under the counts', (tester) async {
    await pump(tester, plan(confirmed: [unit(0, 0)]));
    expect(find.byKey(const Key('recovery-evidence-limit')), findsOneWidget);
    final counts = tester.getTopLeft(find.byKey(const Key('recovery-counts'))).dy;
    final limit = tester.getTopLeft(find.byKey(const Key('recovery-evidence-limit'))).dy;
    expect(limit, greaterThan(counts));
    expect(limit - counts, lessThan(30));
    expect(textOf(tester, 'recovery-evidence-limit'), contains('عدّاد الطابعة'));
  });

  testWidgets('page level evidence drops the limit line instead of weakening it', (tester) async {
    await pump(tester, plan(confirmed: [unit(0, 0)], evidenceLevel: 'PAGE'));
    expect(find.byKey(const Key('recovery-evidence-limit')), findsNothing);
  });

  testWidgets('a copy that half printed shows both states in its own row', (tester) async {
    await pump(
      tester,
      plan(confirmed: [unit(0, 0), unit(0, 1), unit(0, 2)], unknown: [unit(0, 3)]),
    );
    final row = textOf(tester, 'recovery-copy-1');
    expect(row, contains('مؤكد 3 (صفحات 1–3)'));
    expect(row, contains('غير مؤكد 1 (صفحة 4)'));
  });

  testWidgets('pages are the document\'s, one-based, and unit indices are never shown', (tester) async {
    await pump(tester, plan(confirmed: [unit(0, 0)]));
    final row = textOf(tester, 'recovery-copy-1');
    expect(row, contains('صفحة 1'));
    expect(row, isNot(contains('0')));
    expect(row, isNot(contains('وحدة')));
    expect(row.toLowerCase(), isNot(contains('side')));
  });

  testWidgets('two copies are two rows, in copy order', (tester) async {
    await pump(tester, plan(confirmed: [unit(1, 0)], toResend: [unit(0, 0)]));
    expect(find.byKey(const Key('recovery-copy-1')), findsOneWidget);
    expect(find.byKey(const Key('recovery-copy-2')), findsOneWidget);
    expect(textOf(tester, 'recovery-copy-1'), contains('آمن للإرسال 1 (صفحة 1)'));
    expect(textOf(tester, 'recovery-copy-2'), contains('مؤكد 1 (صفحة 1)'));
  });

  testWidgets('the counted noun is written out: dual for two, plural of paucity up to ten', (tester) async {
    await pump(tester, plan(confirmed: [unit(0, 0), unit(0, 1)]));
    expect(textOf(tester, 'recovery-copy-1'), contains('صفحتان'));
    await pump(tester, plan(confirmed: [unit(0, 0), unit(0, 1), unit(0, 2)]));
    expect(textOf(tester, 'recovery-copy-1'), contains('صفحات'));
    await pump(tester, plan(confirmed: [for (var p = 0; p < 11; p++) unit(0, p)]));
    expect(textOf(tester, 'recovery-copy-1'), contains('صفحة 1–11'));
  });

  testWidgets('copies that never started are named, one-based', (tester) async {
    await pump(tester, plan(confirmed: [unit(0, 0)], copiesUntouched: [2, 3]));
    expect(textOf(tester, 'recovery-copies-untouched'), 'نسخ لم تبدأ: 3، 4');
  });

  testWidgets('a plan with no units shows the counts and no invented rows', (tester) async {
    await pump(tester, plan());
    expect(find.byKey(const Key('recovery-copy-1')), findsNothing);
    expect(find.byKey(const Key('recovery-copies-untouched')), findsNothing);
    expect(find.byKey(const Key('recovery-counts')), findsOneWidget);
  });
}
