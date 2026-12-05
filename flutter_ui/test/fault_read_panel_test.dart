import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_read_panel.dart';

/// A stand-in for the row 52.4 matcher: a plain table, plus a record of what it was asked, so a test
/// can prove the panel did or did not consult it.
class _Table implements FaultScreenMatcher {
  _Table([Map<String, FaultScreenMatch>? entries]) : entries = entries ?? <String, FaultScreenMatch>{};

  final Map<String, FaultScreenMatch> entries;
  final List<String> asked = <String>[];

  @override
  FaultScreenMatch? match(String rawText) {
    asked.add(rawText);
    return entries[rawText];
  }
}

const _jam = FaultScreenMatch(
  code: 'E-14',
  meaning: 'Paper jam inside the printer.',
  nextStep: 'Open the rear cover and pull the sheet out.',
  diagnosticId: 'diag-paper-path',
);

Future<void> _pump(WidgetTester tester, FaultReadPanel panel) => tester.pumpWidget(
      MaterialApp(home: Scaffold(body: SingleChildScrollView(child: panel))),
    );

FaultReadPanel _panel({
  required String text,
  required double confidence,
  required FaultScreenMatcher matcher,
  String lang = 'en',
  void Function(String)? onOpenDiagnostic,
}) =>
    FaultReadPanel(
      read: FaultScreenRead(rawText: text, readConfidence: confidence),
      matcher: matcher,
      lang: lang,
      onRetake: () {},
      onOpenDiagnostic: onOpenDiagnostic,
    );

void main() {
  testWidgets('MatchedReadShowsTheTextBesideTheExplanation', (tester) async {
    final table = _Table({'Paper jam in tray 2': _jam});
    await _pump(tester, _panel(text: 'Paper jam in tray 2', confidence: 0.94, matcher: table));

    expect(find.byKey(const Key('faultRead.raw')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);
    expect(find.text('Paper jam inside the printer.'), findsOneWidget);

    // Beside, not stacked: both sit inside the same row, in separate columns.
    final beside = find.byKey(const Key('faultRead.beside'));
    expect(beside, findsOneWidget);
    expect(find.descendant(of: beside, matching: find.byKey(const Key('faultRead.raw'))), findsOneWidget);
    expect(find.descendant(of: beside, matching: find.byKey(const Key('faultRead.explanation'))), findsOneWidget);
    expect(find.descendant(of: beside, matching: find.byType(Expanded)), findsNWidgets(2));

    // The explanation column carries the explanation and not the read text.
    final explanationColumn =
        find.ancestor(of: find.byKey(const Key('faultRead.explanation')), matching: find.byType(Expanded));
    expect(explanationColumn, findsOneWidget);
    expect(find.descendant(of: explanationColumn, matching: find.byKey(const Key('faultRead.raw'))), findsNothing);

    expect(find.byKey(const Key('faultRead.nextStep')), findsOneWidget);
  });

  testWidgets('UnknownReadShowsTheTextAndNoInterpretation', (tester) async {
    // The table has nothing for this text. That is the whole of the unknown state.
    final table = _Table();
    await _pump(tester, _panel(text: 'Service call 0x00A3', confidence: 0.91, matcher: table));

    expect(find.text('Service call 0x00A3'), findsOneWidget);
    expect(find.byKey(const Key('faultRead.raw')), findsOneWidget);

    // The one line that says why there is no explanation - and nothing that explains the message.
    expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    expect(find.byKey(const Key('faultRead.nextStep')), findsNothing);
    expect(find.byKey(const Key('faultRead.diagnostic')), findsNothing);
    expect(find.byKey(const Key('faultRead.beside')), findsNothing);
    expect(find.byKey(const Key('faultRead.unclear')), findsNothing);

    // It was a real read that the table did not know, not a read the panel refused to make.
    expect(table.asked, ['Service call 0x00A3']);
  });

  testWidgets('UnclearReadAsksForAClearerPhotoAndDiagnosesNothing', (tester) async {
    // The table would match this text, so a missing gate would draw a diagnosis here.
    final table = _Table({'Paper jam in tray 2': _jam});
    await _pump(tester, _panel(text: 'Paper jam in tray 2', confidence: 0.31, matcher: table));

    expect(find.byKey(const Key('faultRead.unclear')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.retake')), findsOneWidget);

    // Nothing read, nothing diagnosed, and the matcher was never asked.
    expect(find.byKey(const Key('faultRead.raw')), findsNothing);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
    expect(find.byKey(const Key('faultRead.nextStep')), findsNothing);
    expect(find.byKey(const Key('faultRead.diagnostic')), findsNothing);
    expect(table.asked, isEmpty);
  });

  testWidgets('TheGateOpensAtTheThresholdAndNotBefore', (tester) async {
    // kFaultReadMinConfidence is 0.60: a read below it is not read at all, at it or above it is.
    expect(kFaultReadMinConfidence, 0.60);

    await _pump(
      tester,
      _panel(text: 'Paper jam in tray 2', confidence: 0.59, matcher: _Table({'Paper jam in tray 2': _jam})),
    );
    expect(find.byKey(const Key('faultRead.unclear')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);

    await _pump(
      tester,
      _panel(text: 'Paper jam in tray 2', confidence: 0.60, matcher: _Table({'Paper jam in tray 2': _jam})),
    );
    expect(find.byKey(const Key('faultRead.unclear')), findsNothing);
    expect(find.byKey(const Key('faultRead.explanation')), findsOneWidget);
  });

  testWidgets('AnEmptyReadIsUnclearEvenAtFullConfidence', (tester) async {
    final table = _Table({'': _jam});
    await _pump(tester, _panel(text: '   ', confidence: 1.0, matcher: table));

    expect(find.byKey(const Key('faultRead.unclear')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.raw')), findsNothing);
    expect(table.asked, isEmpty);
  });

  testWidgets('AMatchWithNoMeaningIsNotShownAsADiagnosis', (tester) async {
    // The table had the code but no words for it. That is not an explanation, so it is not drawn.
    final table = _Table({'E-99': const FaultScreenMatch(code: 'E-99', meaning: '  ')});
    await _pump(tester, _panel(text: 'E-99', confidence: 0.88, matcher: table));

    expect(find.byKey(const Key('faultRead.unknown')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.raw')), findsOneWidget);
    expect(find.byKey(const Key('faultRead.explanation')), findsNothing);
  });

  testWidgets('NoDiagnosticButtonWhenTheHostHasNoHandler', (tester) async {
    await _pump(
      tester,
      _panel(text: 'Paper jam in tray 2', confidence: 0.94, matcher: _Table({'Paper jam in tray 2': _jam})),
    );

    // The match carries a diagnostic id, but this build has nowhere to open it: no inert button.
    expect(find.byKey(const Key('faultRead.diagnostic')), findsNothing);
  });

  testWidgets('TheDiagnosticButtonOpensTheLinkedDiagnostic', (tester) async {
    String? opened;
    await _pump(
      tester,
      _panel(
        text: 'Paper jam in tray 2',
        confidence: 0.94,
        matcher: _Table({'Paper jam in tray 2': _jam}),
        onOpenDiagnostic: (id) => opened = id,
      ),
    );

    await tester.tap(find.byKey(const Key('faultRead.diagnostic')));
    await tester.pump();
    expect(opened, 'diag-paper-path');
  });

  testWidgets('UnclearSpeaksArabicWhenThePanelIsArabic', (tester) async {
    await _pump(
      tester,
      _panel(text: 'Paper jam in tray 2', confidence: 0.2, matcher: _Table(), lang: 'ar'),
    );

    expect(find.textContaining('مش واضحة'), findsOneWidget);
    expect(find.textContaining('not clear enough'), findsNothing);
  });
}
