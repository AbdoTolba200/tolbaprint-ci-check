import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/confirm_model_sheet.dart';

Future<bool?> _open(WidgetTester t, BindModel bind, List<String> calls) async {
  bool? result;
  await t.pumpWidget(MaterialApp(
    // 51.57: the sheet words its refusal from the code the host sent, so it reads the app's own table. The harness
    // therefore has to give it the app's own delegates, not a stub: a missing key then fails here exactly as it would
    // in the app, instead of throwing a null check before anything is tapped.
    locale: const Locale('en'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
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

  // 51.57: the refusal is worded by the app from the code, so the assertion is the app's own line and the host's
  // sentence is asserted absent. It used to assert 'Binding failed: READBACK_MISMATCH', which is the host string the
  // patch removed on purpose - a witness for the behaviour rather than against it.
  testWidgets('a refused bind stays open and is named in the screen own words', (t) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await _open(t, (_, __) async => 'READBACK_MISMATCH', []);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('confirm-model-title')), findsOneWidget,
        reason: 'a refused bind must leave the sheet open');
    expect(find.text(l10n.confirmModelRefusedOther('READBACK_MISMATCH')),
        findsOneWidget);
    expect(find.textContaining('Binding failed'), findsNothing,
        reason: 'the host sentence reached the card');
  });

  testWidgets('a known refusal code gets its own line, not the catch-all', (t) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await _open(t, (_, __) async => 'MODEL_CONFIRM_REQUIRED', []);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(find.text(l10n.confirmModelRefusedNotShown), findsOneWidget);
    expect(find.text(l10n.confirmModelRefusedOther('MODEL_CONFIRM_REQUIRED')),
        findsNothing);
  });

  // The thrown case: the sheet has no message path at all - a thrown call becomes the empty code and is worded as
  // "does not know why". So the exception's own words are a host string and must not reach the card; what the test
  // keeps is the claim that the error is shown rather than swallowed.
  testWidgets('a thrown error is shown in the app words and its own message is not', (t) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await _open(t, (_, __) async => throw Exception('boom'), []);
    await t.tap(find.byKey(const Key('confirm-model-confirm')));
    await t.pumpAndSettle();
    expect(find.text(l10n.confirmModelRefusedUnknown), findsOneWidget,
        reason: 'the thrown error must still be shown, not swallowed');
    expect(find.textContaining('boom'), findsNothing,
        reason: 'the exception message reached the card');
  });
}
