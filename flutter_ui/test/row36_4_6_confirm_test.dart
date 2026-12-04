import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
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
    await _open(t, printerName: 'Office HP');
    expect(find.byKey(const ValueKey('interrupted-printer-name')), findsOneWidget);
    expect(find.text('Printer: Office HP'), findsOneWidget);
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
