import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 36.3: a practical alert on busy, no paper, ink or a fault, with the
/// alternatives the engine actually reported. The state line is the printer's
/// own reported text, and no alternative means no alternative - never a guess
/// dressed as help.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  final calls = <MethodCall>[];
  var onlineState = 'ONLINE';
  var readinessState = 'Ready';
  var eligible = <dynamic>[];
  var revalidateAnswer = <String, dynamic>{'ok': true, 'valid': true, 'mustReaskUser': false};
  var submits = 0;

  Map<String, dynamic> printer(String id, String name) => {
        'id': id,
        'displayName': name,
        'vendor': 'HP',
        'model': 'M404',
        'family': 'laser',
        'imageUrl': '',
        'imageAssetKey': 'generic',
        'onlineState': id == 'p1' ? onlineState : 'ONLINE',
        'readinessState': id == 'p1' ? readinessState : 'Ready',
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
      };

  setUp(() {
    calls.clear();
    submits = 0;
    onlineState = 'ONLINE';
    readinessState = 'Ready';
    eligible = <dynamic>[
      {'printerId': 'p1', 'name': 'Office HP', 'score': 12, 'reasons': <String>[]},
    ];
    revalidateAnswer = {'ok': true, 'valid': true, 'mustReaskUser': false};
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> pump(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printer('p1', 'Office HP'), printer('p2', 'Hall Laser')];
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
          return <String, dynamic>{
            'ok': true,
            'chosenPrinterId': 'p1',
            'chosenPrinterName': 'Office HP',
            'trayId': 'tray1',
            'trayName': 'Tray 1',
            'duplex': false,
            'color': true,
            'needsUserConfirmation': false,
            'explanation': <String>[],
            'warnings': <dynamic>[],
            'eligible': eligible,
            'rejected': <dynamic>[],
            'snapshotFacts': <String>[],
          };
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

  testWidgets('Row36_3ABusyPrinterSaysWhatItReportedAndOffersTheEnginesAlternative',
      (tester) async {
    onlineState = 'ONLINE';
    readinessState = 'Busy: printing a job';
    eligible = <dynamic>[
      {'printerId': 'p1', 'name': 'Office HP', 'score': 12, 'reasons': <String>[]},
      {'printerId': 'p2', 'name': 'Hall Laser', 'score': 9, 'reasons': <String>[]},
    ];
    final bridge = await pump(tester);
    expect(find.byKey(const ValueKey('printer-state-alert')), findsOneWidget);
    // The state is the printer's own words, not a paraphrase.
    expect(find.textContaining('Busy: printing a job'), findsOneWidget);
    expect(find.byKey(const ValueKey('printer-state-alternatives')), findsOneWidget);
    expect(find.byKey(const ValueKey('printer-state-use-p2')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('printer-state-use-p2')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(bridge.selectedPrinterId, 'p2');
  });

  testWidgets('Row36_3AStateWithNoReportedAlternativeSaysSoInsteadOfSuggestingOne',
      (tester) async {
    onlineState = 'OFFLINE';
    readinessState = 'No paper in Tray 1';
    await pump(tester);
    expect(find.byKey(const ValueKey('printer-state-alert')), findsOneWidget);
    expect(find.textContaining('No paper in Tray 1'), findsOneWidget);
    expect(find.byKey(const ValueKey('printer-state-no-alternative')), findsOneWidget);
    expect(find.byKey(const ValueKey('printer-state-alternatives')), findsNothing);
  });

  testWidgets('Row36_3APrinterThatReportedNothingGetsNoInventedAlert', (tester) async {
    onlineState = 'unknown';
    readinessState = 'unknown';
    await pump(tester);
    expect(find.byKey(const ValueKey('printer-state-alert')), findsNothing);
  });

  testWidgets('Row36_3AReadyPrinterGetsNoAlert', (tester) async {
    await pump(tester);
    expect(find.byKey(const ValueKey('printer-state-alert')), findsNothing);
  });

  testWidgets('Row36_3APlanThatCannotBeRecheckedSaysSoAndNeverReadsAsCompatible',
      (tester) async {
    revalidateAnswer = <String, dynamic>{'ok': false};
    await pump(tester);
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    expect(find.byKey(const ValueKey('plan-recheck-unavailable')), findsOneWidget);
    // Told, not blocked: the host refused to answer, so nothing is claimed either way.
    expect(submits, 1);
  });
}
