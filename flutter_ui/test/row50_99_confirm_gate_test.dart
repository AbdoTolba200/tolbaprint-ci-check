import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 50.99, second door: the confirm screen's Print button. It is the same rule as the card's, so a printer that is
/// ONLINE and reports ERROR cannot be sent a job from here either, and the button says why.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  var submits = 0;
  var online = 'ONLINE';
  var readiness = 'READY';

  setUp(() {
    submits = 0;
    online = 'ONLINE';
    readiness = 'READY';
  });

  Future<TolbaBridge> pump(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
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
              'onlineState': online,
              'readinessState': readiness,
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

  FilledButton printButton(WidgetTester tester) =>
      tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));

  testWidgets('a printer that is ONLINE and reports ERROR cannot be printed to from the confirm screen',
      (tester) async {
    online = 'ONLINE';
    readiness = 'ERROR';
    await pump(tester);
    expect(printButton(tester).onPressed, isNull);
    expect(find.byKey(const ValueKey('confirm-print-gate-reason')), findsOneWidget);
    expect(find.text('The printer has not reported that it is ready, so nothing is sent to it.'), findsOneWidget);
    expect(submits, 0);
  });

  testWidgets('an OFFLINE printer says it is offline, not that it is unready', (tester) async {
    online = 'OFFLINE';
    readiness = 'READY';
    await pump(tester);
    expect(printButton(tester).onPressed, isNull);
    expect(find.text('This printer is offline, so nothing is sent to it.'), findsOneWidget);
  });

  testWidgets('a ready printer still prints, and no reason line is drawn', (tester) async {
    await pump(tester);
    expect(printButton(tester).onPressed, isNotNull);
    expect(find.byKey(const ValueKey('confirm-print-gate-reason')), findsNothing);
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(submits, 1);
  });

  testWidgets('an ONLINE printer that reported nothing about readiness still prints', (tester) async {
    online = 'ONLINE';
    readiness = '';
    await pump(tester);
    expect(printButton(tester).onPressed, isNotNull);
  });
}
