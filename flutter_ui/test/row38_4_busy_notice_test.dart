import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 38.4: the confirm screen shows what the host reported about a busy printer - the alternative when there
/// is one, and the reason when there is not. Nothing is shown when the printer is not busy, and nothing is
/// invented when the host does not answer at all.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  var busyAnswer = <String, dynamic>{'ok': true};
  var busyAnswers = true;
  final busyArgs = <Map<dynamic, dynamic>>[];

  setUp(() {
    busyAnswer = <String, dynamic>{'ok': true};
    busyAnswers = true;
    busyArgs.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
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
        case 'getBusyNotice':
          busyArgs.add(call.arguments as Map<dynamic, dynamic>);
          if (!busyAnswers) throw MissingPluginException('no answer');
          return busyAnswer;
        case 'getEngineFlags':
          return <String, dynamic>{
            'ok': true,
            'flags': <String, dynamic>{'securePrintPin': true},
          };
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        case 'getUndoHoldState':
          return <String, dynamic>{'ok': true, 'state': 'NONE', 'undoPossible': false};
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
  });
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Future<TolbaBridge> pumpScreen(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    return bridge;
  }

  String noticeText(WidgetTester t) {
    final text = t.widget<Text>(find.byKey(const Key('confirm.busyNotice')));
    return text.data ?? text.textSpan?.toPlainText() ?? '';
  }

  testWidgets('a busy printer with a free alternative shows the offer', (t) async {
    busyAnswer = <String, dynamic>{
      'ok': true,
      'alternative': <String, dynamic>{
        'printerId': 'p2',
        'displayName': 'Printer b',
        'textAr': '«Office HP» مشغولة؛ Printer b متوافقة ومتاحة الآن.',
        'expectedWaitMs': 30000,
        'switchAutomatically': false,
      },
      'reasonAr': null,
    };
    await pumpScreen(t);
    expect(find.byKey(const Key('confirm.busyNotice')), findsOneWidget);
    expect(noticeText(t), contains('Printer b'));
  });

  testWidgets('a busy printer with nothing free shows the reason', (t) async {
    busyAnswer = <String, dynamic>{
      'ok': true,
      'alternative': null,
      'reasonAr': '«Office HP» مشغولة، ولا توجد طابعة متوافقة متاحة الآن؛ سيبقى الطلب عليها.',
    };
    await pumpScreen(t);
    expect(find.byKey(const Key('confirm.busyNotice')), findsOneWidget);
    expect(noticeText(t), contains('لا توجد طابعة متوافقة'));
  });

  testWidgets('an idle printer shows nothing at all', (t) async {
    busyAnswer = <String, dynamic>{'ok': true, 'alternative': null, 'reasonAr': null};
    await pumpScreen(t);
    expect(find.byKey(const Key('confirm.busyNotice')), findsNothing);
  });

  testWidgets('a host that does not answer shows nothing, and the screen still builds', (t) async {
    busyAnswers = false;
    await pumpScreen(t);
    expect(find.byKey(const Key('confirm.busyNotice')), findsNothing);
    expect(find.byType(PrintConfirmScreen), findsOneWidget);
  });

  testWidgets('the notice is asked for the selected printer and the pages this job would print',
      (t) async {
    await pumpScreen(t);
    expect(busyArgs, isNotEmpty);
    expect(busyArgs.first['printerId'], 'p1');
    expect(busyArgs.first['copies'], 1);
    expect(busyArgs.first['pages'], 2);
  });
}
