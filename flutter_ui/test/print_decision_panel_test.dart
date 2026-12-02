import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

PrintDecisionVm _plan(String printerId, String name) => PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': printerId,
      'chosenPrinterName': name,
      'needsUserConfirmation': false,
    })!;

void main() {
  testWidgets('a slow earlier answer never replaces the newer plan', (tester) async {
    final first = Completer<PrintDecisionVm?>();
    final second = Completer<PrintDecisionVm?>();
    final shown = <String?>[];
    var calls = 0;

    Future<PrintDecisionVm?> load() {
      calls++;
      return calls == 1 ? first.future : second.future;
    }

    Widget host(String printerId) => MaterialApp(
          home: Scaffold(
            body: PrintDecisionPanel(
              load: load,
              selectedPrinterId: printerId,
              onUsePrinter: (_) {},
              onLoaded: (d) => shown.add(d?.chosenPrinterId),
            ),
          ),
        );

    await tester.pumpWidget(host('pA'));
    await tester.pump();

    // The user switches printer while the first plan is still loading.
    await tester.pumpWidget(host('pB'));
    await tester.pump();
    expect(calls, 2);

    // The newer answer lands first.
    second.complete(_plan('pB', 'Printer B'));
    await tester.pumpAndSettle();
    expect(find.text('Printer B'), findsOneWidget);

    // The older answer lands late: it belongs to a printer the user left.
    first.complete(_plan('pA', 'Printer A'));
    await tester.pumpAndSettle();
    expect(find.text('Printer A'), findsNothing);
    expect(find.text('Printer B'), findsOneWidget);
    expect(shown.last, 'pB');
  });

  testWidgets('a failed load shows the unavailable line, not a progress bar',
      (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: PrintDecisionPanel(
          load: () async => throw StateError('boom'),
          selectedPrinterId: 'pA',
          onUsePrinter: (_) {},
          onLoaded: (_) {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('decision-unavailable')), findsOneWidget);
  });
}
