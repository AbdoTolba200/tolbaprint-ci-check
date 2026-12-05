import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// Spec 30.6: a printer the user picked is never silently replaced. A valid manual choice is kept and
/// the difference from the engine's preference is stated. An invalid one is not swapped either: the
/// panel says it cannot take the job and leaves the decision to the user.
///
/// Reach: these mount the real PrintDecisionPanel with the shape the host sends. If the panel stops
/// comparing the selected printer with `eligible` / `rejected`, both statements disappear and these fail.
PrintDecisionVm _plan({List<Map<String, Object?>> eligible = const [], List<Map<String, Object?>> rejected = const []}) =>
    PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'pBest',
      'chosenPrinterName': 'Best Printer',
      'needsUserConfirmation': false,
      'eligible': eligible,
      'rejected': rejected,
    })!;

Widget _host(PrintDecisionVm d, String selected, List<String> used) => MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: SingleChildScrollView(
          child: PrintDecisionPanel(
            load: () async => d,
            selectedPrinterId: selected,
            onUsePrinter: used.add,
            onLoaded: (_) {},
          ),
        ),
      ),
    );

void main() {
  testWidgets('valid manual choice: kept, and the engine preference is named', (t) async {
    final used = <String>[];
    final d = _plan(eligible: [
      {'printerId': 'pBest', 'name': 'Best Printer', 'reasons': <String>[]},
      {'printerId': 'pMine', 'name': 'My Printer', 'reasons': <String>[]},
    ]);
    await t.pumpWidget(_host(d, 'pMine', used));
    await t.pumpAndSettle();
    final kept = find.byKey(const ValueKey('decision-choice-kept'));
    expect(kept, findsOneWidget);
    expect(t.widget<Text>(kept).data, contains('Best Printer'));
    expect(find.byKey(const ValueKey('decision-choice-invalid')), findsNothing);
    // Not swapped: nothing was selected on the user's behalf.
    expect(used, isEmpty);
  });

  testWidgets('invalid manual choice: stated, reasons shown, never swapped', (t) async {
    final used = <String>[];
    final d = _plan(
      eligible: [
        {'printerId': 'pBest', 'name': 'Best Printer', 'reasons': <String>[]},
      ],
      rejected: [
        {'printerId': 'pMine', 'name': 'My Printer', 'reasons': ['Out of paper']},
      ],
    );
    await t.pumpWidget(_host(d, 'pMine', used));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-choice-invalid')), findsOneWidget);
    expect(find.text('Out of paper'), findsWidgets);
    expect(find.byKey(const ValueKey('decision-choice-kept')), findsNothing);
    expect(used, isEmpty);
    // Swapping is an explicit tap only.
    await t.tap(find.byKey(const ValueKey('decision-use-chosen')));
    expect(used, ['pBest']);
  });

  testWidgets('invalid choice with no eligible printer is still stated', (t) async {
    final d = PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': '',
      'rejected': [
        {'printerId': 'pMine', 'name': 'My Printer', 'reasons': ['Offline']},
      ],
    })!;
    await t.pumpWidget(_host(d, 'pMine', <String>[]));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-nochoice')), findsOneWidget);
    expect(find.byKey(const ValueKey('decision-choice-invalid')), findsOneWidget);
  });
}
