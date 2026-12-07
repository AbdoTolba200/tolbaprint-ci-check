import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';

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
  /// When set, the host leaves the submit unanswered until this completes.
  Completer<void>? submitHold;
  var submitAnswer = <String, dynamic>{};
  var previewComplete = true;
  var previewPages = 2;
  final traceIds = <String>[];
  final sections = <AppSection>[];

  setUp(() {
    holdState = 'HELD';
    submits = 0;
    submitHold = null;
    previewComplete = true;
    previewPages = 2;
    traceIds.clear();
    sections.clear();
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
          final hold = submitHold;
          if (hold != null) await hold.future;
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
    PrintConfirmScreen screen() => PrintConfirmScreen(bridge: bridge, setSection: sections.add);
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
  testWidgets('row 50.6: nothing is sent before a summary the user can edit', (tester) async {
    await pumpScreen(tester);
    // The summary is on screen: the printer and the document this job will use.
    expect(find.textContaining('Office HP'), findsWidgets);
    expect(find.textContaining('doc.pdf'), findsWidgets);
    // Showing the summary sent nothing.
    expect(submits, 0);
    expect(printButton(tester).onPressed, isNotNull);

    // The user can edit: a real button that goes back to setup and sends nothing.
    final edit = find.widgetWithText(OutlinedButton, 'Edit settings');
    expect(edit, findsOneWidget);
    expect(tester.widget<OutlinedButton>(edit).onPressed, isNotNull);
    await tester.tap(edit);
    await tester.pump();
    expect(sections, [AppSection.printSetup]);
    expect(submits, 0, reason: 'editing is not sending');

    // Only the explicit Print press sends, once.
    await tapPrint(tester);
    expect(submits, 1);
    // The engine ends the hold, so the bridge stops watching it and no timer is
    // left behind. A hold that never ends is the test's gap, not the app's: the
    // watch is bounded and the bridge stops it on dispose.
    holdState = 'DISPATCHED';
    await advance(tester, 5);
  });

  testWidgets(
      'row 73: submit shows progress on the button and never sends twice',
      (tester) async {
    await pumpScreen(tester);
    final hold = Completer<void>();
    submitHold = hold;
    // The host is left holding the submit. The Completer is completed in a
    // teardown as well as in the test body, so a failed assertion turns into a
    // red test instead of a job that never finishes.
    addTearDown(() {
      if (!hold.isCompleted) hold.complete();
    });

    await tapPrint(tester);
    await tester.pump();

    final progress = find.descendant(
      of: find.byKey(const Key('confirm-submit')),
      matching: find.byType(CircularProgressIndicator),
    );
    expect(progress, findsOneWidget,
        reason: 'the button shows the submit is in flight');

    // A second press while the first is unanswered sends nothing again.
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    expect(submits, 1, reason: 'one press is one submit');

    hold.complete();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(progress, findsNothing,
        reason: 'progress ends when the host answers');

    holdState = 'DISPATCHED';
    await advance(tester, 5);
  });
}
