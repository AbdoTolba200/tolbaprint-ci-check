import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_read_panel.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_error_fault_matcher.dart';

/// Row 52.9, first half: a jam message reaches the user with the steps that fix it.
///
/// The table holds ordered steps and a stop condition; the panel used to receive one derived
/// summary string and had no field for either. This test holds the wiring that fixes that.
///
/// Assertions are structural on purpose - the step text lives in a generated table, and a test
/// that hard-coded it would fail on a regeneration that changed nothing about the panel:
/// 1. four steps are drawn, each keyed faultRead.step.N;
/// 2. they are numbered in order, so no step tells the user to do another step's work first;
/// 3. the stop condition is drawn under its own label;
/// 4. the stop condition is NOT numbered and is not one of the steps. That is the invariant:
///    "stop and call service" is a different instruction from "do this next", and a reader who
///    sees it as step 5 keeps trying instead of stopping.
///
/// Mutations that must turn this red: deleting the stop-condition block; appending the stop
/// condition to the steps so it renders as step 5; reversing the steps order.
void main() {
  Future<void> mount(WidgetTester t, FaultScreenMatcher matcher, {String lang = 'en'}) async {
    t.view.physicalSize = const Size(900, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: FaultReadPanel(
            read: const FaultScreenRead(rawText: 'Paper jam in the document feeder', readConfidence: 1.0),
            matcher: matcher,
            lang: lang,
            onRetake: () {},
          ),
        ),
      ),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('a jam message draws its steps in order and the stop condition apart', (t) async {
    await mount(t, const PrinterErrorTableMatcher());

    final steps = <String>[];
    for (var i = 0; i < 4; i++) {
      final finder = find.byKey(Key('faultRead.step.$i'));
      expect(finder, findsOneWidget, reason: 'step $i is drawn');
      // The key sits on the Padding that spaces the step, and the instruction is its child Text.
      final text = t.widget<Text>(find.descendant(of: finder, matching: find.byType(Text))).data!;
      expect(text, startsWith('${i + 1}. '),
          reason: 'step ${i + 1} carries its own number, so the order is readable');
      steps.add(text);
    }

    expect(steps.toSet().length, 4, reason: 'four distinct instructions, not one line four times');

    final stopFinder = find.byKey(const Key('faultRead.stopCondition'));
    expect(stopFinder, findsOneWidget, reason: 'the stop condition reaches the user');
    final stop = t.widget<Text>(stopFinder).data!;

    expect(stop, isNot(matches(RegExp(r'^\d+\.\s'))),
        reason: 'the stop condition is not a numbered step');
    expect(steps.any((s) => s.contains(stop)), isFalse,
        reason: 'the stop condition is not folded into the steps above it');
    expect(find.text('When to stop'), findsOneWidget,
        reason: 'it is labelled as its own kind of instruction');
  });

  testWidgets('a match with no steps keeps its one instruction, and draws no empty stop label',
      (t) async {
    await mount(
      t,
      const _FixedMatcher(
        FaultScreenMatch(code: 'X1', meaning: 'Meaning', nextStep: 'Do the one thing'),
      ),
    );

    expect(find.byKey(const Key('faultRead.nextStep')), findsOneWidget,
        reason: 'the fallback keeps the single instruction the panel drew before');
    expect(find.byKey(const Key('faultRead.stopCondition')), findsNothing,
        reason: 'no stop condition, no label and no gap');
    expect(find.text('When to stop'), findsNothing);
  });
}

class _FixedMatcher implements FaultScreenMatcher {
  const _FixedMatcher(this.fixed);
  final FaultScreenMatch fixed;

  @override
  FaultScreenMatch? match(String rawText) => fixed;
}
