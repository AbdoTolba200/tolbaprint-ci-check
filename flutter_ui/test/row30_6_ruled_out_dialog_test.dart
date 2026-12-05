import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_decision_panel.dart';

/// Spec 30.6, Print pressed on a printer the engine ruled out: a dialog with the engine's reasons, "print anyway"
/// and "go back". Never a swap, never a silent refusal, never a silent send.
PrintDecisionVm _plan({List<Map<String, Object?>> eligible = const [], List<Map<String, Object?>> rejected = const []}) =>
    PrintDecisionVm.fromMap({
      'ok': true,
      'chosenPrinterId': 'pBest',
      'chosenPrinterName': 'Best Printer',
      'eligible': eligible,
      'rejected': rejected,
    })!;

final _mine = {'printerId': 'pMine', 'name': 'My Printer', 'reasons': ['Out of paper', 'Offline']};

void main() {
  test('ruledOutSelection: rejected selection is reported, eligible or unknown is not', () {
    final d = _plan(eligible: [
      {'printerId': 'pBest', 'name': 'Best Printer', 'reasons': <String>[]}
    ], rejected: [_mine]);
    expect(ruledOutSelection(d, 'pMine')?.reasons, ['Out of paper', 'Offline']);
    expect(ruledOutSelection(d, 'pBest'), isNull);
    expect(ruledOutSelection(d, 'pOther'), isNull);
    expect(ruledOutSelection(d, ''), isNull);
    expect(ruledOutSelection(null, 'pMine'), isNull, reason: 'no plan means no claim');
  });

  Future<bool?> open(WidgetTester t, DecisionCandidate c, String tapKey, {String lang = 'en'}) async {
    bool? result;
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      home: Scaffold(
        body: Builder(
          builder: (ctx) => TextButton(
            key: const ValueKey('open'),
            onPressed: () async => result = await showRuledOutChoiceDialog(ctx, c),
            child: const Text('go'),
          ),
        ),
      ),
    ));
    await t.tap(find.byKey(const ValueKey('open')));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('ruled-out-dialog')), findsOneWidget);
    expect(find.text('My Printer'), findsOneWidget);
    expect(find.text('Out of paper'), findsOneWidget);
    expect(find.text('Offline'), findsOneWidget);
    await t.tap(find.byKey(ValueKey(tapKey)));
    await t.pumpAndSettle();
    return result;
  }

  final cand = ruledOutSelection(_plan(rejected: [_mine]), 'pMine')!;

  testWidgets('print anyway returns true', (t) async {
    expect(await open(t, cand, 'ruled-out-anyway'), isTrue);
  });

  testWidgets('go back returns false', (t) async {
    expect(await open(t, cand, 'ruled-out-back'), isFalse);
  });

  testWidgets('Arabic copy renders', (t) async {
    expect(await open(t, cand, 'ruled-out-back', lang: 'ar'), isFalse);
  });

  // The dialog only protects the user if the Print path calls it. The confirm screen is too heavy to mount here, so this
  // reads its source: remove the call from _decisionStillValid and this fails.
  test('the confirm screen asks before sending on a ruled-out printer', () {
    final f = File('lib/src/screens/print_confirm_screen.dart');
    expect(f.existsSync(), isTrue, reason: 'run from flutter_ui; this guard must load its fixture');
    final src = f.readAsStringSync();
    final start = src.indexOf('Future<bool> _decisionStillValid(');
    expect(start, greaterThan(0));
    final body = src.substring(start, start + 1400);
    expect(body, contains('ruledOutSelection(shown, printerId)'));
    expect(body, contains('showRuledOutChoiceDialog(context, ruledOut)'));
    expect(body.indexOf('showRuledOutChoiceDialog'), lessThan(body.indexOf('shown.chosenPrinterId != printerId')));
  });
}
