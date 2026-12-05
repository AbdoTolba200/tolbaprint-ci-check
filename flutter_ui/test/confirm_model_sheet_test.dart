import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/confirm_model_sheet.dart';

Future<bool?> _open(WidgetTester t, BindModel bind, List<String> calls) async {
  bool? result;
  await t.pumpWidget(MaterialApp(
    home: Builder(
      builder: (ctx) => Scaffold(
        body: TextButton(
          onPressed: () async {
            result = await ConfirmModelSheet.show(ctx,
                printerId: 'p1',
                printerName: 'Office',
                candidateModel: 'HP M404',
                bind: (id, m) {
                  calls.add('$id|$m');
                  return bind(id, m);
                });
          },
          child: const Text('open'),
        ),
      ),
    ),
  ));
  await t.tap(find.text('open'));
  await t.pumpAndSettle();
  return result;
}

void main() {
  testWidgets('confirm binds that printer+model and closes with true',
      (t) async {
    final calls = <String>[];
    await _open(t, (_, __) async => null, calls);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(calls, ['p1|HP M404']);
    expect(find.byKey(const Key('confirm-model-title')), findsNothing);
  });

  testWidgets('failed write stays open and shows the failure', (t) async {
    await _open(t, (_, __) async => 'READBACK_MISMATCH', []);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('confirm-model-title')), findsOneWidget);
    expect(find.textContaining('Binding failed: READBACK_MISMATCH'),
        findsOneWidget);
  });

  testWidgets('a thrown error is shown, not swallowed', (t) async {
    await _open(t, (_, __) async => throw Exception('boom'), []);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(find.textContaining('boom'), findsOneWidget);
  });
}
