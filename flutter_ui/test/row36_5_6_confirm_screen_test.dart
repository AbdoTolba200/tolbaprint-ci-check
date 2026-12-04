import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  var setupCanSubmit = true;
  var submits = 0;
  var submitAnswer = <String, dynamic>{};
  var previewComplete = true;
  var previewPages = 2;

  setUp(() {
    setupCanSubmit = true;
    submits = 0;
    previewComplete = true;
    submitAnswer = <String, dynamic>{'ok': false, 'errorCode': 'DISPATCH_FAILED'};
  });

  TolbaBridge? _lastBridge;
  void tester_view(WidgetTester t) {
    t.view.physicalSize = const Size(400, 2800);
    t.view.devicePixelRatio = 1.0;
  }

  Future<TolbaBridge> pump(WidgetTester tester, {bool simple = true}) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    _lastBridge = bridge;
    addTearDown(bridge.dispose);
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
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
            'canSubmit': setupCanSubmit,
            // IPP so the secure-print field is available: the PIN is what gives
            // the held submit a request trace id, and that is what the bridge
            // watches the hold with.
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'submitPrintPlan':
          submits++;
          return submitAnswer;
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
    bridge.updateSimpleMode(simple);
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

  FilledButton printButton(WidgetTester t) => t.widget<FilledButton>(find.byKey(const Key('confirm-submit')));

  testWidgets('Row36_5PrintIsDisabledWhenTheEngineSaysTheJobCannotBeSubmitted', (t) async {
    setupCanSubmit = false;
    await pump(t);
    expect(printButton(t).onPressed, isNull);
    expect(submits, 0);
  });

  testWidgets('Row36_5RefusedSubmitShowsNoSuccessAndNoJobCard', (t) async {
    await pump(t);
    expect(printButton(t).onPressed, isNotNull);
    await t.tap(find.byKey(const Key('confirm-submit')));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(submits, 1);
    expect(find.byKey(const ValueKey('undo-hold-card')), findsNothing);
    expect(find.textContaining('sent successfully'), findsNothing);
    expect(find.textContaining('Sent'), findsNothing);
    // the button comes back so the user can act on the real result
    expect(printButton(t).onPressed, isNotNull);
  });

  testWidgets('Row36_6SimpleModeHidesTheAdvancedCardAdvancedModeShowsIt', (t) async {
    await pump(t, simple: true);
    expect(find.text(pfs('en', 'setupSectionAdvanced')), findsNothing);
    await t.pumpWidget(const SizedBox.shrink());
    await pump(t, simple: false);
    expect(find.text(pfs('en', 'setupSectionAdvanced')), findsOneWidget);
  });

  testWidgets('Row45_2ConfirmScreenDoesNotOverflowAt200PercentTextInArabicRtl', (t) async {
    await pump(t);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    // Rebuild the same screen under 2x text and RTL; the harness bridge above is still mocked.
    tester_view(t);
    final prev = FlutterError.onError;
    final seen = <String>[];
    FlutterError.onError = (d) => seen.add(d.toString());
    await t.pumpWidget(MediaQuery(
      data: const MediaQueryData(size: Size(400, 2800), textScaler: TextScaler.linear(2.0)),
      child: Directionality(
        textDirection: TextDirection.rtl,
        child: MaterialApp(
          locale: const Locale('ar'),
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          home: Scaffold(body: PrintConfirmScreen(bridge: _lastBridge!, setSection: (_) {})),
        ),
      ),
    ));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    FlutterError.onError = prev;
    expect(seen, isEmpty, reason: seen.join('\n---\n'));
  });

  testWidgets('Row36_1ConfirmScreenShowsCopiesPaperQualityOrSaysNotReported', (t) async {
    await pump(t, simple: false);
    final l10n = AppLocalizations.of(t.element(find.byType(PrintConfirmScreen)));
    expect(find.text(l10n.setupQuality), findsWidgets);
    expect(find.text(l10n.setupPaperSource), findsWidgets);
  });
}
