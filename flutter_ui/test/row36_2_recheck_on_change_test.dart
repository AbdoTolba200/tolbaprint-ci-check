import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 36.2: changing the printer is a manual act, and the plan is checked
/// again the moment it changes - on the change itself, and once more right
/// before the send. A plan that belongs to a different printer is not this
/// job's plan, so it is never re-checked on the way out.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  final calls = <MethodCall>[];
  var explainAnswer = <String, dynamic>{};
  var revalidateAnswer = <String, dynamic>{};
  var submits = 0;

  Map<String, dynamic> plan({
    String chosenPrinterId = 'p1',
    bool needsUserConfirmation = false,
  }) =>
      {
        'ok': true,
        'chosenPrinterId': chosenPrinterId,
        'chosenPrinterName': chosenPrinterId == 'p1' ? 'Office HP' : 'Hall Laser',
        'trayId': 'tray1',
        'trayName': 'Tray 1',
        'duplex': false,
        'color': true,
        'needsUserConfirmation': needsUserConfirmation,
        'explanation': ['chosen for paper and duplex'],
        'warnings': <dynamic>[],
        'eligible': <dynamic>[
          {'printerId': chosenPrinterId, 'name': 'Office HP', 'score': 12, 'reasons': <String>[]},
        ],
        'rejected': <dynamic>[],
        'snapshotFacts': <String>[],
      };

  setUp(() {
    calls.clear();
    submits = 0;
    explainAnswer = plan();
    revalidateAnswer = {
      'ok': true,
      'valid': true,
      'mustReaskUser': false,
      'changes': <dynamic>[],
      'chosenPrinterId': 'p1',
      'chosenPrinterName': 'Office HP',
      'trayId': 'tray1',
      'trayName': 'Tray 1',
    };
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> pump(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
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
            },
            <String, dynamic>{
              'id': 'p2',
              'displayName': 'Hall Laser',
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
              'ipAddress': '10.0.0.6',
              'lastSeenText': '',
              'hasConsumables': false,
              'hasTrayData': false,
              'hasLiveStatus': false,
              'catalogMatchType': 'generic_fallback',
              'catalogMatchConfidence': 0.0,
              'catalogDisplayLabel': 'Printer',
              'visualRepresentative': false,
            },
          ];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 1024,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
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
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'explainPrintDecision':
          return explainAnswer;
        case 'revalidatePrintDecision':
          return revalidateAnswer;
        case 'submitPrintPlan':
          submits++;
          return <String, dynamic>{'ok': false, 'errorCode': 'DISPATCH_FAILED'};
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    bridge.updateSimpleMode(true);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  Future<void> tapPrint(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('Row36_2ThePlanIsRecheckedRightBeforeTheSendAndNamesItsPrinterAndTray',
      (tester) async {
    await pump(tester);
    await tapPrint(tester);
    final revalidate = calls.where((c) => c.method == 'revalidatePrintDecision').toList();
    expect(revalidate, hasLength(1));
    expect(revalidate.single.arguments['printerId'], 'p1');
    expect(revalidate.single.arguments['trayId'], 'tray1');
    // The re-check happens before the send, never after it.
    final revalidateAt = calls.indexWhere((c) => c.method == 'revalidatePrintDecision');
    final submitAt = calls.indexWhere((c) => c.method == 'submitPrintPlan');
    expect(submitAt, greaterThan(revalidateAt));
    expect(submits, 1);
  });

  testWidgets('Row36_2APlanForAnotherPrinterIsNotThisJobsPlanAndIsNotRechecked',
      (tester) async {
    explainAnswer = plan(chosenPrinterId: 'p2');
    await pump(tester);
    await tapPrint(tester);
    expect(calls.where((c) => c.method == 'revalidatePrintDecision'), isEmpty);
    expect(submits, 1);
  });

  testWidgets('Row36_2AChangedPlanHoldsTheSendUntilTheUserSeesWhatChanged', (tester) async {
    revalidateAnswer = {
      'ok': true,
      'valid': false,
      'mustReaskUser': true,
      'changes': <dynamic>[
        {'code': 'tray', 'text': 'Tray 1 is empty, Tray 2 will be used', 'source': 'engine'},
      ],
      'chosenPrinterId': 'p1',
      'chosenPrinterName': 'Office HP',
      'trayId': 'tray2',
      'trayName': 'Tray 2',
    };
    await pump(tester);
    await tapPrint(tester);
    expect(find.byKey(const ValueKey('decision-changes-dialog')), findsOneWidget);
    expect(submits, 0);
    await tester.tap(find.byKey(const ValueKey('decision-changes-confirm')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(submits, 1);
  });

  testWidgets('Row36_2AHostThatCannotAnswerNeitherBlocksNorClaimsThePlanIsValid',
      (tester) async {
    revalidateAnswer = <String, dynamic>{'ok': false};
    await pump(tester);
    await tapPrint(tester);
    expect(find.byKey(const ValueKey('decision-changes-dialog')), findsNothing);
    expect(submits, 1);
  });

  testWidgets('Row36_2UsingTheSuggestedPrinterIsATapAndItRechecksTheNewPlan',
      (tester) async {
    explainAnswer = plan(chosenPrinterId: 'p2');
    final bridge = await pump(tester);
    expect(find.byKey(const ValueKey('decision-use-chosen')), findsOneWidget);
    final before = calls.where((c) => c.method == 'explainPrintDecision').length;
    await tester.tap(find.byKey(const ValueKey('decision-use-chosen')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(bridge.selectedPrinterId, 'p2');
    final after = calls.where((c) => c.method == 'explainPrintDecision').length;
    expect(after, greaterThan(before));
  });
}
