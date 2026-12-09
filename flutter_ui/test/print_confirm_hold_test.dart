import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

/// The screen's held branch, end to end through the real bridge and a mocked
/// host channel: a held job keeps Print off while the app still controls it, and
/// Print comes back only when the engine says the job is over.
///
/// The channel mock answers with plain maps, because that is what the bridge
/// reads: `_invokeOp` keeps the reply of `invokeMethod<Map<dynamic, dynamic>>` as
/// its payload, `submitPrintPlan` casts it with `.cast<String, dynamic>()`, and
/// `getUndoHoldState` rebuilds a String-keyed map from it. `clearSecurePrint`
/// counts as a clear only when the op was available, the error empty and the
/// payload's `ok` is not false, so `{'ok': true}` is what makes it count.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  // The engine's answer to getUndoHoldState, changed between pumps.
  var holdState = 'HELD';
  var submits = 0;
  var cleared = 0;
  var submitAnswer = <String, dynamic>{};
  var previewComplete = true;
  var previewPages = 2;
  final traceIds = <String>[];

  setUp(() {
    holdState = 'HELD';
    submits = 0;
    cleared = 0;
    previewComplete = true;
    previewPages = 2;
    traceIds.clear();
    submitAnswer = <String, dynamic>{'held': true, 'holdId': 'HOLD_trace-1'};
  });

  Map<String, dynamic> holdAnswer() {
    final held = holdState == 'HELD';
    return {
      'ok': true,
      'state': holdState,
      'holdId': 'HOLD_trace-1',
      'remainingMs': held ? 20000 : 0,
      'undoPossible': held,
      if (holdState == 'FAILED') 'failureCode': 'DISPATCH_FAILED',
    };
  }

  /// The screen is one long list and the submit button is its last child, so the
  /// default 800x600 test window never builds it and the finder finds nothing.
  /// print_flow_test uses the same window for the same screen.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  /// Pumps the screen. [rebuild] rebuilds the parent, the way the app shell does
  /// when the bridge changes, so a rebuild can be forced from a test.
  Future<TolbaBridge> pumpScreen(WidgetTester tester, {ValueNotifier<int>? rebuild}) async {
    useTallViewport(tester);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    // The handler is per test: drop it so a later test cannot inherit it.
    addTearDown(() =>
        tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[
            <String, dynamic>{
              'id': 'p1',
              'displayName': 'Office HP',
              'vendor': 'HP',
              'model': 'M404',
              'family': 'laser',
              'imageUrl': '',
              'imageAssetKey': 'generic',
              'onlineState': 'online',
              'readinessState': 'ready',
              'confidenceLabel': '',
              'confidenceScore': 1.0,
              'connectionKind': 'lan',
              'primaryProtocol': 'IPP',
              'ipAddress': '10.0.0.5',
              'lastSeenText': '',
              'hasConsumables': false,
              'hasTrayData': false,
              'hasLiveStatus': false,
              'catalogMatchType': 'generic_fallback',
              'catalogMatchConfidence': 0.0,
              'catalogDisplayLabel': 'Printer',
              'visualRepresentative': false,
            }
          ];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          // The document identity the acknowledgement keys on. Empty when the
          // test wants the incomplete case.
          return <String, dynamic>{
            'hasSource': previewComplete,
            'previewKind': previewComplete ? 'pdf' : 'none',
            'fileName': previewComplete ? 'doc.pdf' : '',
            'mimeType': previewComplete ? 'application/pdf' : '',
            'sizeBytes': previewComplete ? 1024 : -1,
            'pageSelectionSupported': previewComplete,
            // Kept apart from previewComplete, so a test can take the page
            // count away while the file itself stays.
            'totalPages': previewComplete ? previewPages : 0,
            'selectedPages': <int>[],
            'pageRange': 'All',
            'canSubmit': previewComplete,
            'previewAvailable': previewComplete,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'pageCount': 2,
            'pageRange': 'All',
            'canSubmit': true,
            // IPP so the secure-print field is available: the PIN is what gives
            // the held submit a request trace id, and that is what the bridge
            // watches the hold with.
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'setSecurePrint':
          traceIds.add('${call.arguments is Map ? (call.arguments as Map)['requestTraceId'] : ''}');
          return <String, dynamic>{'ok': true};
        case 'submitPrintPlan':
          submits++;
          return submitAnswer;
        case 'getUndoHoldState':
          return holdAnswer();
        case 'getEngineFlags':
          return <String, dynamic>{
            'ok': true,
            'flags': <String, dynamic>{'securePrintPin': true},
          };
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        case 'clearSecurePrint':
          cleared++;
          return <String, dynamic>{'ok': true};
        default:
          // Anything else behaves like an older host: the bridge treats it as
          // unavailable and the screen shows nothing extra.
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    // A real document identity, so the acknowledgement keys on something and
    // the comparison in the screen is proven to be real, not two nulls.
    await bridge.pickPrintSource();
    expect(bridge.preview.fileName, 'doc.pdf', reason: 'the test needs a document');
    expect(bridge.preview.totalPages, 2, reason: 'the test needs a page count');
    // One factory for the screen, so the two shapes below cannot drift apart.
    PrintConfirmScreen screen() => PrintConfirmScreen(bridge: bridge, setSection: (_) {});
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      // The screen is a body, and the app shell always puts it inside a
      // Scaffold. Its hold-window ChoiceChips need that Material ancestor: with
      // no Material above them the whole list fails to build, and nothing below
      // the chips (the submit button included) exists to find.
      home: Scaffold(
        body: rebuild == null
            ? screen()
            : ValueListenableBuilder<int>(
                valueListenable: rebuild,
                builder: (_, __, ___) => screen(),
              ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  FilledButton printButton(WidgetTester tester) =>
      tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));

  /// A Text's line, whether it is plain or rich: the card may render either, and
  /// reading `data` alone would return null for a rich one.
  String textOf(WidgetTester tester, String key) {
    final text = tester.widget<Text>(find.byKey(ValueKey(key)));
    return text.data ?? text.textSpan?.toPlainText() ?? '';
  }

  String cardTitle(WidgetTester tester) => textOf(tester, 'undo-hold-title');
  String cardBody(WidgetTester tester) => textOf(tester, 'undo-hold-body');

  /// Let the card's poll (2s) and the bridge's poll (2s) run, then let the
  /// answers settle before the next assertion.
  Future<void> advance(WidgetTester tester, int seconds) async {
    await tester.pump(Duration(seconds: seconds));
    await tester.pump();
    await tester.pump();
  }

  Future<void> tapPrint(WidgetTester tester) async {
    // A secure job needs its PIN before Print: this is what gives the held
    // submit a request trace id for the bridge to watch.
    if (find.byKey(const ValueKey('secure-print-pin')).evaluate().isNotEmpty) {
      await tester.enterText(find.byKey(const ValueKey('secure-print-pin')), '1234');
      await tester.pump();
    }
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('a held job keeps Print off until the engine reports the result', (tester) async {
    await pumpScreen(tester);
    expect(printButton(tester).onPressed, isNotNull, reason: 'nothing held yet');

    await tapPrint(tester);
    expect(submits, 1);
    expect(find.byKey(const ValueKey('undo-hold-card')), findsOneWidget);
    expect(cardTitle(tester), undoHoldText('en', 'title'));
    expect(printButton(tester).onPressed, isNull,
        reason: 'held: the app still controls the job, so no second one is sent');
    expect(find.byKey(const ValueKey('hold-window-5')), findsNothing,
        reason: 'the window choice is pointless while a hold exists');
    // Hiding the window chips must not take the undo control with them: the live window is the only
    // place a person can stop a job, so it has to be on screen while the job is held.
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsOneWidget,
        reason: 'while the job is held the undo control is the whole point of the window');

    // The engine is sending the job: still not the end.
    holdState = 'DISPATCHING';
    await advance(tester, 3);
    expect(cardTitle(tester), undoHoldText('en', 'dispatchingTitle'));
    expect(printButton(tester).onPressed, isNull,
        reason: 'dispatching is not the end: the PIN store and the gate stay');

    // The engine reports the job sent: the card keeps the result and the screen stops offering
    // controls for a job that has left the app.
    holdState = 'DISPATCHED';
    await advance(tester, 3);
    expect(cardTitle(tester), undoHoldText('en', 'dispatchedTitle'));
    // The job is with the printer. A Print button under this card would send the same document again,
    // which is a duplicate page: gate run 48313801172's printing and confirmed captures both still
    // offered it. It comes back when the card is dismissed.
    expect(find.byKey(const Key('confirm-submit')), findsNothing,
        reason: 'no second send while the card holds a job the printer already has');
    expect(find.byKey(const ValueKey('hold-window-5')), findsNothing,
        reason: 'the window choice is for the next send; under a card that reports this one it read as '
            'an undo promise for a job that had already left the app');
    // The PIN is cleared on send and never saved, so the card under a dispatched job held only an
    // empty field and a live eye: a control for a job the printer already has. It goes away with the
    // action bar. The printer summary stays, because that is information, not a control.
    expect(find.byKey(const ValueKey('secure-print-pin')), findsNothing,
        reason: 'no PIN field under a job that has already gone');
    expect(cleared, greaterThan(0), reason: 'the PIN store is released when the job is over');
    await advance(tester, 5);
  });

  testWidgets('row 9: the undo window starts at ten seconds and can be turned off', (tester) async {
    expect(kDefaultUndoHoldSeconds, 10);
    await pumpScreen(tester);
    ChoiceChip chip(int s) => tester.widget<ChoiceChip>(find.byKey(ValueKey('hold-window-$s')));
    expect(chip(10).selected, isTrue);
    expect(chip(5).selected, isFalse);
    expect(chip(0).selected, isFalse);
    await tester.tap(find.byKey(const ValueKey('hold-window-0')));
    await tester.pump();
    expect(chip(0).selected, isTrue);
    expect(chip(10).selected, isFalse);
  });

  testWidgets('a job that may have printed asks before the next send', (tester) async {
    await pumpScreen(tester);
    await tapPrint(tester);
    expect(find.byKey(const ValueKey('undo-hold-card')), findsOneWidget);

    holdState = 'FAILED';
    await advance(tester, 3);
    expect(cardBody(tester), undoHoldText('en', 'failedMayHavePrinted'));
    expect(printButton(tester).onPressed, isNotNull);
    // A failed hold is a final state, so the store is released the same way a
    // dispatched one is.
    expect(cleared, greaterThan(0), reason: 'a failed hold releases the PIN store too');

    // Print is pressable, but it opens the acknowledgement instead of sending.
    await tapPrint(tester);
    expect(find.byKey(const ValueKey('printer-ack-dialog')), findsOneWidget);
    expect(find.text(undoHoldText('en', 'ackTitle')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('printer-ack-cancel')));
    await tester.pump();
    expect(submits, 1, reason: 'cancelling the acknowledgement sends nothing');
    await advance(tester, 5);
  });

  testWidgets('a parent rebuild does not wipe the acknowledgement', (tester) async {
    final rebuild = ValueNotifier<int>(0);
    addTearDown(rebuild.dispose);
    await pumpScreen(tester, rebuild: rebuild);
    await tapPrint(tester);

    holdState = 'FAILED';
    await advance(tester, 3);
    expect(cardBody(tester), undoHoldText('en', 'failedMayHavePrinted'));

    // The shell rebuilds the screen, the way it does when the bridge changes.
    // Same printer and same document, so the acknowledgement must survive: it
    // is about whether the last job printed, not about this build.
    rebuild.value++;
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));

    await tapPrint(tester);
    expect(find.byKey(const ValueKey('printer-ack-dialog')), findsOneWidget,
        reason: 'a rebuild must not drop the acknowledgement');
    await tester.tap(find.byKey(const ValueKey('printer-ack-cancel')));
    await tester.pump();
    expect(submits, 1);
    await advance(tester, 5);
  });

  testWidgets('an incomplete identity does not wipe the acknowledgement', (tester) async {
    final rebuild = ValueNotifier<int>(0);
    addTearDown(rebuild.dispose);
    final bridge = await pumpScreen(tester, rebuild: rebuild);
    await tapPrint(tester);

    holdState = 'FAILED';
    await advance(tester, 3);
    expect(cardBody(tester), undoHoldText('en', 'failedMayHavePrinted'));

    // Only the page count goes away: the file and the printer stay, so Print is
    // still pressable and the acknowledgement is what this test is about. Half a
    // state is not a different job, so the acknowledgement stays; only a
    // complete identity that differs may clear it.
    previewPages = 0;
    await bridge.pickPrintSource();
    expect(bridge.preview.totalPages, 0, reason: 'the identity must be incomplete now');
    expect(bridge.preview.fileName, 'doc.pdf', reason: 'the file itself stays');
    rebuild.value++;
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));

    await tapPrint(tester);
    expect(find.byKey(const ValueKey('printer-ack-dialog')), findsOneWidget,
        reason: 'an incomplete identity must not clear the acknowledgement');
    await tester.tap(find.byKey(const ValueKey('printer-ack-cancel')));
    await tester.pump();
    expect(submits, 1);
    await advance(tester, 5);
  });

  testWidgets('a retry after a rejected request mints a fresh trace id', (tester) async {
    submitAnswer = <String, dynamic>{
      'submitted': false,
      'error': 'INVALID_REQUEST_TRACE_ID',
    };
    await pumpScreen(tester);

    await tapPrint(tester);
    expect(submits, 1);
    expect(find.text(undoHoldText('en', 'submitNotSent')), findsOneWidget);
    expect(printButton(tester).onPressed, isNotNull,
        reason: 'nothing was sent: a retry needs no acknowledgement');

    await tapPrint(tester);
    expect(submits, 2, reason: 'the second tap really sends a second attempt');
    expect(traceIds.length, 2, reason: 'one request trace id per attempt');
    expect(traceIds[0].isNotEmpty, isTrue);
    expect(traceIds[0], isNot(traceIds[1]),
        reason: 'a retry must not reuse the request trace id');
  });

  test('the unconfirmed submit line says what to do in Arabic too', () {
    expect(undoHoldText('ar', 'submitUnconfirmed'), contains('الطابعة'));
    expect(undoHoldText('ar', 'submitNotSent'), contains('لم يُرسل'));
  });
}
