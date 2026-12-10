import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

PrintDecisionVm _plan({String id = 'p1', String name = 'HP LaserJet', List<DecisionNote> warnings = const []}) => PrintDecisionVm(
      chosenPrinterId: id,
      chosenPrinterName: name,
      trayId: 't1',
      trayName: 'Tray 1',
      duplexRaw: 'DUPLEX_LONG_EDGE',
      colorRaw: 'MONOCHROME',
      needsUserConfirmation: false,
      autoPickAllowed: true,
      explanation: const ['Closest ready printer'],
      warnings: warnings,
      eligible: const [
        DecisionCandidate(printerId: 'p1', name: 'HP LaserJet', score: 9, reasons: [DecisionReason(code: '', text: 'ready')]),
        DecisionCandidate(printerId: 'p2', name: 'Brother', score: 7, reasons: [DecisionReason(code: '', text: 'farther')]),
      ],
      rejected: const [DecisionCandidate(printerId: 'p3', name: 'Old Canon', reasons: [DecisionReason(code: '', text: 'offline')])],
      snapshotFacts: const [],
    );

Future<void> _pump(WidgetTester t, PrintDecisionVm? Function() plan, {String selected = 'p1', void Function(String)? onUse}) async {
  await t.pumpWidget(MaterialApp(
    locale: const Locale('en'),
    home: Scaffold(
      body: SingleChildScrollView(
        child: PrintDecisionPanel(load: () async => plan(), selectedPrinterId: selected, onUsePrinter: onUse ?? (_) {}, onLoaded: (_) {}),
      ),
    ),
  ));
  await t.pumpAndSettle();
}

void main() {
  _scoreMain();
  testWidgets('Row36_1PlanSummaryShowsPrinterReasonTrayDuplexColour', (t) async {
    await _pump(t, () => _plan());
    expect(find.text('HP LaserJet'), findsWidgets);
    expect(find.text('Closest ready printer'), findsOneWidget);
    expect(find.text('Tray 1'), findsOneWidget);
    expect(find.text('Two-sided'), findsOneWidget);
    expect(find.text('Black and white'), findsOneWidget);
  });

  testWidgets('Row36_1NoPlanFromHostShowsUnavailableNotAFilledSummary', (t) async {
    await _pump(t, () => null);
    expect(find.byKey(const ValueKey('decision-unavailable')), findsOneWidget);
    expect(find.text('Tray 1'), findsNothing);
  });

  testWidgets('Row36_2ManualPrinterChangeIsAnExplicitTapAndNeverAutomatic', (t) async {
    String? used;
    await _pump(t, () => _plan(id: 'p2', name: 'Brother'), selected: 'p1', onUse: (id) => used = id);
    expect(used, isNull);
    await t.tap(find.byKey(const ValueKey('decision-use-chosen')));
    await t.pumpAndSettle();
    expect(used, 'p2');
  });

  testWidgets('Row36_3WarningAndAlternativesAreBothShownWithTheirSource', (t) async {
    await _pump(t, () => _plan(warnings: const [DecisionNote(code: 'SUPPLY_LOW_C', text: 'Cyan is low', source: 'snapshot')]));
    expect(find.textContaining('Cyan is low'), findsOneWidget);
    expect(find.textContaining('snapshot'), findsOneWidget);
    expect(find.byKey(const ValueKey('decision-alternatives')), findsOneWidget);
    expect(find.byKey(const ValueKey('decision-rejected')), findsOneWidget);
  });
}

void _scoreMain() {
  Future<void> pumpWith(WidgetTester t, {required bool scores}) async {
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintDecisionPanel(
            load: () async => _plan(),
            selectedPrinterId: 'p1',
            onUsePrinter: (_) {},
            onLoaded: (_) {},
            showScores: scores,
          ),
        ),
      ),
    ));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const ValueKey('decision-alternatives')));
    await t.pumpAndSettle();
  }

  testWidgets('Row36_6AdvancedShowsTheEngineScoreSimpleDoesNot', (t) async {
    await pumpWith(t, scores: false);
    expect(find.byKey(const ValueKey('decision-score-p2')), findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
    await pumpWith(t, scores: true);
    expect(find.text('Score: 7'), findsOneWidget);
  });
}
