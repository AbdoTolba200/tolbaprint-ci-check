import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';

Future<void> _open(WidgetTester t, {String printerName = ''}) async {
  await t.pumpWidget(MaterialApp(
    locale: const Locale('en'),
    home: Builder(
      builder: (ctx) => Scaffold(
        body: TextButton(
          onPressed: () => showInterruptedSendDialog(ctx,
              canContinue: true,
              totalPages: 12,
              printerName: printerName,
              send: const InterruptedSendVm(
                submissionKey: 'k',
                printerId: 'p1',
                updatedAtMs: 1,
                confirmedUnits: 3,
                uncertainUnits: 1,
                remainingUnits: 4,
                totalUnits: 8,
              )),
          child: const Text('open'),
        ),
      ),
    ),
  ));
  await t.tap(find.text('open'));
  await t.pumpAndSettle();
}

void main() {
  testWidgets('Row36_4DialogNamesThePrinterAndTheCountsTheRecordHas', (t) async {
    const String name = 'Office HP';
    await _open(t, printerName: name);
    expect(find.byKey(const ValueKey('interrupted-printer-name')), findsOneWidget);
    // The dialog composes "Printer: " with isolateValue(name), so the line carries U+2068 ... U+2069
    // around the name. The expectation is that composed string, not the bare literal.
    expect(find.text('Printer: ${isolateValue(name)}'), findsOneWidget);
    // confirmed 3, maybe-on-paper 1, remaining 4 all appear in the dialog text
    final texts = t.widgetList<Text>(find.descendant(of: find.byKey(const ValueKey('interrupted-send-dialog')), matching: find.byType(Text))).map((e) => e.data ?? '').join(' | ');
    expect(texts, contains('3'));
    expect(texts, contains('4'));
  });

  testWidgets('Row36_4NoPrinterNameMeansNoPrinterLine', (t) async {
    await _open(t);
    expect(find.byKey(const ValueKey('interrupted-printer-name')), findsNothing);
  });
}
