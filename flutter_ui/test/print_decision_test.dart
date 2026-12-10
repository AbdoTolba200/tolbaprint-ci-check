import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_strings.dart';

PrintDecisionVm decision({
  String printerId = 'p1',
  String name = 'HP LaserJet',
  bool needsConfirm = false,
  bool autoPick = true,
}) =>
    PrintDecisionVm(
      chosenPrinterId: printerId,
      chosenPrinterName: name,
      trayId: 't1',
      trayName: 'Tray 1',
      duplexRaw: 'DUPLEX_LONG_EDGE',
      colorRaw: 'MONOCHROME',
      needsUserConfirmation: needsConfirm,
      autoPickAllowed: autoPick,
      explanation: const ['اخترت هذه الطابعة لأنها الأقرب.'],
      warnings: const [
        DecisionNote(code: 'SUPPLY_LOW_C', text: 'الحبر السماوي منخفض', source: 'snapshot'),
      ],
      eligible: const [
        DecisionCandidate(printerId: 'p1', name: 'HP LaserJet', score: 9, reasons: [DecisionReason(code: '', text: 'ready')]),
        DecisionCandidate(printerId: 'p2', name: 'Brother', score: 7, reasons: [DecisionReason(code: '', text: 'farther')]),
      ],
      rejected: const [
        DecisionCandidate(printerId: 'p3', name: 'Old Canon', reasons: [DecisionReason(code: '', text: 'offline')]),
      ],
      snapshotFacts: const ['duplex: declared'],
    );

void main() {
  test('strings exist in both languages', () {
    for (final k in decisionStringKeys) {
      expect(decisionText('ar', k).trim().isNotEmpty, isTrue, reason: k);
      expect(decisionText('en', k).trim().isNotEmpty, isTrue, reason: k);
    }
  });

  test('duplex and colour labels never guess an unknown shape', () {
    expect(duplexLabel('en', true), 'Two-sided');
    expect(duplexLabel('en', 'DUPLEX_LONG_EDGE'), 'Two-sided');
    expect(duplexLabel('en', 'SIMPLEX'), 'One-sided');
    expect(duplexLabel('en', null), isNull);
    expect(duplexLabel('en', 'SOMETHING_ELSE'), isNull);
    expect(colourLabel('en', 'MONOCHROME'), 'Black and white');
    expect(colourLabel('en', 'COLOR'), 'Colour');
    expect(colourLabel('en', 42), isNull);
  });

  test('fromMap reads a plan and keeps raw duplex/colour for revalidation', () {
    final d = PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'p1',
      'chosenPrinterName': 'HP',
      'trayId': 't1',
      'trayName': 'Tray 1',
      'duplex': 'DUPLEX_LONG_EDGE',
      'color': false,
      'needsUserConfirmation': true,
      'autoPickAllowed': false,
      'explanation': ['سطر'],
      'warnings': [
        {'code': 'TRAY_LOW', 'text': 'الورق قليل', 'source': 'snapshot'}
      ],
      'eligible': [
        {'printerId': 'p1', 'name': 'HP', 'score': 9, 'reasons': ['ready']}
      ],
      'rejected': [
        {'printerId': 'p2', 'name': 'Canon', 'reasons': ['offline']}
      ],
      'snapshotFacts': ['duplex: declared'],
    })!;
    expect(d.hasChoice, isTrue);
    expect(d.duplexRaw, 'DUPLEX_LONG_EDGE');
    expect(d.colorRaw, false);
    expect(d.needsUserConfirmation, isTrue);
    expect(d.autoPickAllowed, isFalse);
    expect(d.warnings.single.code, 'TRAY_LOW');
    expect(d.warnings.single.source, 'snapshot');
    expect(d.rejected.single.reasonTexts, ['offline']);
    expect(d.snapshotFacts, ['duplex: declared']);
    expect(d.valid, isNull);
    expect(PrintDecisionVm.fromMap({'ok': false}), isNull);
    expect(PrintDecisionVm.fromMap(null), isNull);
  });

  test('fromMap reads the revalidation verdict and its changes', () {
    final d = PrintDecisionVm.fromMap({
      'ok': true,
      'valid': false,
      'mustReaskUser': true,
      'chosenPrinterId': 'p1',
      'changes': [
        {'code': 'PRINTER_CHANGED', 'text': 'تغيّرت الطابعة', 'source': 'revalidate'}
      ],
    })!;
    expect(d.valid, isFalse);
    expect(d.mustReaskUser, isTrue);
    expect(d.changes.single.code, 'PRINTER_CHANGED');
  });

  test('the response never carries the request-only fields, and nothing is invented', () {
    // shownWarnings and previouslyNeedsConfirmation are request parameters. The
    // plan response does not echo them, so there is nothing to read back and no
    // field pretending there is.
    final d = PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'p1',
      'valid': true,
      'mustReaskUser': false,
    })!;
    expect(d.chosenPrinterId, 'p1');
    expect(d.valid, isTrue);
    expect(d.mustReaskUser, isFalse);
    expect(d.changes, isEmpty);
  });

  test('request-only keys echoed in the response change nothing', () {
    // A stale or hostile host may still echo the request parameters. The model
    // has no field for them, so they cannot steer anything: this pins that the
    // rest of the parse is unaffected and nothing is taken from them.
    final d = PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'p1',
      'valid': true,
      'mustReaskUser': false,
      'shownWarningCodes': ['TRAY_LOW'],
      'shownWarnings': [
        {'printerId': 'p9', 'code': 'TRAY_LOW'},
      ],
      'previouslyNeedsConfirmation': true,
    })!;
    expect(d.chosenPrinterId, 'p1');
    expect(d.valid, isTrue);
    expect(d.mustReaskUser, isFalse);
    expect(d.changes, isEmpty);
    expect(d.warnings, isEmpty);
  });

  group('the revalidate request memory', () {
    PrintDecisionVm shownPlan({String printerId = 'p1', bool needsConfirmation = false}) =>
        PrintDecisionVm.fromMap({
          'ok': true,
          'chosenPrinterId': printerId,
          'warnings': [
            {'code': 'TRAY_LOW', 'text': 'x', 'source': 'tray'},
            {'code': '', 'text': 'a note with no code', 'source': 'tray'},
          ],
          'needsUserConfirmation': needsConfirmation,
        })!;

    test('both fields carry the values the user was shown', () {
      final memory = decisionMemoryFor(
        shown: shownPlan(needsConfirmation: true),
        revalidatingPrinterId: 'p1',
      );
      expect(memory.shownWarnings, [
        {'printerId': 'p1', 'code': 'TRAY_LOW'},
      ]);
      expect(memory.previouslyNeedsConfirmation, isTrue);
      expect(memory.isEmpty, isFalse);
    });

    test('a different printer still gets the list, keyed by the printer it was shown for', () {
      final memory = decisionMemoryFor(
        shown: shownPlan(needsConfirmation: true),
        revalidatingPrinterId: 'p2',
      );
      // The engine keys each entry, so A's codes are ignored rather than
      // misapplied when B is revalidated.
      expect(memory.shownWarnings, [
        {'printerId': 'p1', 'code': 'TRAY_LOW'},
      ]);
      // The confirmation claim is about p1, so it does not travel to p2.
      expect(memory.previouslyNeedsConfirmation, isNull);
    });

    test('every entry carries its own printer, never the one being revalidated', () {
      final memory = decisionMemoryFor(shown: shownPlan(), revalidatingPrinterId: 'p2');
      expect(memory.shownWarnings, isNotEmpty);
      expect(memory.shownWarnings.every((e) => e['printerId'] == 'p1'), isTrue);
      expect(memory.shownWarnings.any((e) => e['printerId'] == 'p2'), isFalse);
    });

    test('two blank ids never match, and no list is sent without a printer', () {
      final memory = decisionMemoryFor(
        shown: shownPlan(printerId: '', needsConfirmation: true),
        revalidatingPrinterId: '',
      );
      expect(memory.isEmpty, isTrue);
    });

    test('confirmation is set only when it was true', () {
      final memory = decisionMemoryFor(shown: shownPlan(), revalidatingPrinterId: 'p1');
      expect(memory.previouslyNeedsConfirmation, isNull);
      expect(memory.shownWarnings, [
        {'printerId': 'p1', 'code': 'TRAY_LOW'},
      ]);
    });

    test('a plan with no warnings sends no warning list', () {
      final plan = PrintDecisionVm.fromMap({
        'ok': true,
        'chosenPrinterId': 'p1',
        'needsUserConfirmation': true,
      })!;
      final memory = decisionMemoryFor(shown: plan, revalidatingPrinterId: 'p1');
      expect(memory.shownWarnings, isEmpty);
      expect(memory.previouslyNeedsConfirmation, isTrue);
    });
  });

  Future<void> pumpPanel(
    WidgetTester tester, {
    required Future<PrintDecisionVm?> Function() load,
    String selected = 'p1',
    void Function(String)? onUse,
    void Function(PrintDecisionVm?)? onLoaded,
  }) async {
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintDecisionPanel(
            load: load,
            selectedPrinterId: selected,
            onUsePrinter: onUse ?? (_) {},
            onLoaded: onLoaded ?? (_) {},
          ),
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  testWidgets('shows the plan as used, with warnings, and no auto-switch', (tester) async {
    String? used;
    await pumpPanel(tester, load: () async => decision(), onUse: (id) => used = id);
    expect(find.text('HP LaserJet'), findsOneWidget);
    expect(find.text('Tray 1'), findsOneWidget);
    expect(find.text('Two-sided'), findsOneWidget);
    expect(find.text('Black and white'), findsOneWidget);
    // The engine explanation is shown as received, in Arabic.
    expect(find.text('اخترت هذه الطابعة لأنها الأقرب.'), findsOneWidget);
    // A warning carries its source label.
    expect(find.textContaining('snapshot'), findsOneWidget);
    // Same printer as selected: no "use this printer" button at all.
    expect(find.byKey(const ValueKey('decision-use-chosen')), findsNothing);
    expect(used, isNull);
  });

  testWidgets('a different suggestion is offered, never applied (the user\'s own eligible choice is kept)', (tester) async {
    String? used;
    await pumpPanel(
      tester,
      load: () async => decision(printerId: 'p2', name: 'Brother'),
      selected: 'p1',
      onUse: (id) => used = id,
    );
    // p1 is in the eligible list, so since 30.6 the panel says the choice is kept, not that it differs.
    expect(find.byKey(const ValueKey('decision-choice-kept')), findsOneWidget);
    expect(used, isNull); // nothing happened on its own
    await tester.tap(find.byKey(const ValueKey('decision-use-chosen')));
    await tester.pumpAndSettle();
    expect(used, 'p2');
  });

  testWidgets('a selection in neither list: the suggestion differs, and nothing is applied', (tester) async {
    String? used;
    await pumpPanel(
      tester,
      load: () async => decision(printerId: 'p2', name: 'Brother'),
      selected: 'p9',
      onUse: (id) => used = id,
    );
    expect(find.byKey(const ValueKey('decision-differs')), findsOneWidget);
    expect(used, isNull); // nothing happened on its own
    await tester.tap(find.byKey(const ValueKey('decision-use-chosen')));
    await tester.pumpAndSettle();
    expect(used, 'p2');
  });

  testWidgets('needsUserConfirmation is stated, and unavailable hides the plan', (tester) async {
    await pumpPanel(tester, load: () async => decision(needsConfirm: true));
    expect(find.byKey(const ValueKey('decision-needs-confirm')), findsOneWidget);

    // A fresh mount: the panel loads on init, so a second widget at the same
    // position would keep the plan it already had.
    await tester.pumpWidget(const SizedBox.shrink());
    await pumpPanel(tester, load: () async => null);
    expect(find.byKey(const ValueKey('decision-unavailable')), findsOneWidget);
    expect(find.text('HP LaserJet'), findsNothing);
  });

  testWidgets('no choice found: says so instead of showing a printer', (tester) async {
    await pumpPanel(
      tester,
      load: () async => const PrintDecisionVm(
        chosenPrinterId: '',
        chosenPrinterName: '',
        trayId: '',
        trayName: '',
        duplexRaw: null,
        colorRaw: null,
        needsUserConfirmation: false,
        autoPickAllowed: false,
        explanation: [],
        warnings: [],
        eligible: [],
        rejected: [],
        snapshotFacts: [],
      ),
    );
    expect(find.byKey(const ValueKey('decision-nochoice')), findsOneWidget);
  });

  testWidgets('refresh asks again; onLoaded reports the plan in view', (tester) async {
    var calls = 0;
    PrintDecisionVm? seen;
    await pumpPanel(
      tester,
      load: () async {
        calls++;
        return decision();
      },
      onLoaded: (d) => seen = d,
    );
    expect(calls, 1);
    expect(seen?.chosenPrinterId, 'p1');
    await tester.tap(find.byKey(const ValueKey('decision-refresh')));
    await tester.pumpAndSettle();
    expect(calls, 2);
  });

  testWidgets('changes dialog confirms only on an explicit tap', (tester) async {
    bool? answer;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              answer = await showDecisionChangesDialog(ctx, const [
                DecisionNote(code: 'TRAY_CHANGED', text: 'تغيّر الدرج', source: 'revalidate'),
              ]);
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-changes-dialog')), findsOneWidget);
    expect(find.text('تغيّر الدرج'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('decision-changes-back')));
    await tester.pumpAndSettle();
    expect(answer, isFalse);

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('decision-changes-confirm')));
    await tester.pumpAndSettle();
    expect(answer, isTrue);
  });
}
