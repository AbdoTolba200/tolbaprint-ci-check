import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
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
    expect(ruledOutSelection(d, 'pMine')?.reasonTexts, ['Out of paper', 'Offline']);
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

  // The dialog only protects the user if the Print path calls it. These tests pump the real confirm screen on a
  // real bridge, with only the host channel answered, and press the real Print button.
  group('the real confirm screen', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    const eventsChannel = MethodChannel('com.mtolba.printerhubpro/events');

    Future<({TolbaBridge bridge, List<MethodCall> calls})> pumpConfirm(WidgetTester tester, {required bool selectedIsRuledOut}) async {
      final calls = <MethodCall>[];
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(eventsChannel, (c) async {
        if (c.method == 'listen' || c.method == 'cancel') return null;
        throw MissingPluginException();
      });
      messenger.setMockMethodCallHandler(channel, (c) async {
        calls.add(c);
        switch (c.method) {
          case 'getBootstrap':
            return <String, Object?>{
              // Row 50.99 put one gate in front of every door that starts a print, and that gate
              // reads the printer's two reported halves: a printer that reported nothing is not a
              // printer the app may send to. These two are printers the engine ruled out while the
              // app can still reach them, which is the case this row is about - an unreachable
              // printer never reaches the ruled-out dialog at all.
              'printers': [
                {
                  'id': 'pMine',
                  'displayName': 'My Printer',
                  'onlineState': 'ONLINE',
                  'readinessState': 'READY',
                },
                {
                  'id': 'pBest',
                  'displayName': 'Best Printer',
                  'onlineState': 'ONLINE',
                  'readinessState': 'READY',
                },
              ],
            };
          case 'getPrintSetupState':
            return <String, Object?>{'canSubmit': true, 'fileName': 'a.pdf', 'pageCount': 1};
          case 'explainPrintDecision':
            return <String, Object?>{
              'ok': true,
              'chosenPrinterId': 'pBest',
              'chosenPrinterName': 'Best Printer',
              'eligible': [
                {'printerId': 'pBest', 'name': 'Best Printer', 'reasons': <String>[]}
              ],
              'rejected': [_mine],
            };
          case 'submitPrintPlan':
            return <String, Object?>{'submitted': true};
        }
        throw MissingPluginException();
      });
      final bridge = TolbaBridge();
      await tester.runAsync(() => bridge.bootstrap());
      bridge.selectPrinter(selectedIsRuledOut ? 'pMine' : 'pBest');
      tester.view.physicalSize = const Size(800, 4000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
      ));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      // The channel handlers are cleared in a teardown because they are not timers. The bridge is
      // released by the test body through _close, because the binding checks for pending timers
      // before teardowns run and a bridge disposed there is still holding its ticker.
      addTearDown(() {
        messenger.setMockMethodCallHandler(channel, null);
        messenger.setMockMethodCallHandler(eventsChannel, null);
      });
      return (bridge: bridge, calls: calls);
    }

    int submits(List<MethodCall> calls) =>
        calls.where((c) => c.method == 'submitPrintPlan' || c.method == 'submitPrintJob').length;

    testWidgets('Print on a ruled-out printer asks first and sends nothing; go back sends nothing',
        (tester) async {
      final host = await pumpConfirm(tester, selectedIsRuledOut: true);
      final calls = host.calls;
      expect(calls.any((c) => c.method == 'explainPrintDecision'), isTrue, reason: 'the plan was loaded and shown');
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      expect(find.byKey(const ValueKey('ruled-out-dialog')), findsOneWidget);
      expect(
        find.descendant(of: find.byKey(const ValueKey('ruled-out-dialog')), matching: find.text('Out of paper')),
        findsOneWidget,
      );
      expect(submits(calls), 0, reason: 'nothing is sent while the dialog is open');

      await tester.tap(find.byKey(const ValueKey('ruled-out-back')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      expect(find.byKey(const ValueKey('ruled-out-dialog')), findsNothing);
      expect(submits(calls), 0, reason: 'going back sends nothing');
      await _close(tester, host.bridge);
    });

    testWidgets('print anyway sends exactly once, for the printer the user kept', (tester) async {
      final host = await pumpConfirm(tester, selectedIsRuledOut: true);
      final calls = host.calls;
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      expect(submits(calls), 0);
      await tester.tap(find.byKey(const ValueKey('ruled-out-anyway')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      final sent = calls.where((c) => c.method == 'submitPrintPlan').toList();
      expect(sent, hasLength(1));
      expect((sent.single.arguments as Map)['printerId'], 'pMine', reason: 'never swapped to the suggested printer');
      await _close(tester, host.bridge);
    });

    testWidgets('a printer the engine chose is not interrupted by the dialog', (tester) async {
      await pumpConfirm(tester, selectedIsRuledOut: false);
      await tester.tap(find.byKey(const Key('confirm-submit')));
      await tester.pump(const Duration(milliseconds: 600));
      await tester.pump(const Duration(milliseconds: 600));
      expect(find.byKey(const ValueKey('ruled-out-dialog')), findsNothing);
    });
  });
}

/// The bridge rule: unmount the screen, then release the bridge, inside the test body.
Future<void> _close(WidgetTester tester, TolbaBridge bridge) async {
  await tester.pumpWidget(const SizedBox());
  bridge.dispose();
}
