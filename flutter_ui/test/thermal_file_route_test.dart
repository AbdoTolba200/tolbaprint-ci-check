import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';

/// Rows 44.1 and 44.2: a thermal printer prints the source file itself.
///
/// The thermal path was built in Kotlin - ThermalPrint builds the bytes, the repository refuses a
/// file that is not raw ZPL or EPL by name - and nothing in the app could reach it: no Dart wrapper,
/// no call site. This is the call site, and these are its two claims: the source id the host already
/// sent reaches it, and a file the host refused is a sentence on the screen rather than a silent
/// nothing.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  List<String> thermalCalls = <String>[];
  int submits = 0;
  Map<String, dynamic> thermalAnswer = <String, dynamic>{'ok': true};

  setUp(() {
    thermalCalls = <String>[];
    submits = 0;
    thermalAnswer = <String, dynamic>{'ok': true};
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
        'id': 'p1',
        'displayName': 'Shop thermal',
        'vendor': 'Zebra',
        'model': 'ZD220',
        'family': 'thermal',
        'printerCategory': 'thermal',
        'imageUrl': '',
        'imageAssetKey': 'generic',
        'onlineState': 'online',
        'readinessState': 'ready',
        'confidenceLabel': '',
        'confidenceScore': 1.0,
        'connectionKind': 'lan',
        'primaryProtocol': 'RAW',
        'ipAddress': '10.0.0.9',
        'lastSeenText': '',
        'hasConsumables': false,
        'hasTrayData': false,
        'hasLiveStatus': false,
        'catalogMatchType': 'generic_fallback',
        'catalogMatchConfidence': 0.0,
        'catalogDisplayLabel': 'Printer',
        'visualRepresentative': false,
      };

  Map<String, dynamic> previewMap() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'raw',
        'fileName': 'shelf.zpl',
        'mimeType': 'application/octet-stream',
        'sizeBytes': 96,
        'pageSelectionSupported': false,
        'totalPages': 1,
        'selectedPages': <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': '',
        // The host already sends this; until now Dart dropped it.
        'sourceId': 'src-1',
      };

  Future<TolbaBridge> pumpScreen(WidgetTester tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    addTearDown(() => tester.binding.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));

    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
        case 'getPreviewState':
          return previewMap();
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'shelf.zpl',
            'mimeType': 'application/octet-stream',
            'pageCount': 1,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{'protocol': 'RAW'},
          };
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'getUndoHoldState':
          return <String, dynamic>{'state': 'none'};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        case 'printThermalFile':
          final args = Map<String, dynamic>.from(call.arguments as Map);
          thermalCalls.add('${args['printerId']}|${args['sourceId']}');
          return thermalAnswer;
        case 'submitPrintPlan':
          submits++;
          return <String, dynamic>{'ok': true};
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });

    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    expect(bridge.preview.sourceId, 'src-1', reason: 'the test needs the host source id');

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

  testWidgets('44.1/44.2: Print on a thermal printer sends the source id, not a plan',
      (tester) async {
    await pumpScreen(tester);
    await tapPrint(tester);

    expect(thermalCalls, <String>['p1|src-1'],
        reason: 'the thermal route carries the printer and the id the host sent, and nothing else');
    expect(submits, 0,
        reason: 'a thermal printer has no page model: the plan submit is not the door for it');
  });

  testWidgets('44.1/44.2: a file the host refused is a sentence, not a silent nothing',
      (tester) async {
    thermalAnswer = <String, dynamic>{'ok': false, 'error': 'NOT_ZPL_OR_EPL'};
    await pumpScreen(tester);
    await tapPrint(tester);

    expect(find.byKey(const ValueKey('thermal-refusal')), findsOneWidget,
        reason: 'a refusal the host named is said on the screen that asked');
    final text = tester.widget<Text>(find.byKey(const ValueKey('thermal-refusal')));
    expect(text.data, pfs('en', 'thermalNotRawLabel'),
        reason: 'the sentence is the one this refusal is worded with, in the language on screen');
  });
}
