import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 50.89: the warning about what the format loses is shown on the source step only, so the person
/// who reaches the confirm step has lost it before they send - and they have already committed the file
/// and set the job up.
///
/// Two halves, both witnessed here:
///  1. the confirm step asks the host for the note itself. The source step's fetch is fire-and-forget
///     and it happens when the FILE changes; the bridge asks again when the PRINTER changes. Neither
///     runs for someone who is already on this screen, and neither is a promise that the answer belongs
///     to the file and printer this screen is about to send. In this test nothing else asks - the file
///     is picked after the printer is selected, and pickPrintSource does not refresh - so a note that
///     appears is a note this screen asked for.
///  2. the host's sentence is shown here whenever there is one, not only when the route is TEXT. The
///     REFUSED case is the one that matters most: the send will refuse that file, and this is the last
///     screen before it. Before this patch the note lived inside the text-ask card, which only exists
///     for the TEXT route, so a refusal sentence could not reach this step at all.
///
/// The mutation that must make these fail: deleting the `unawaited(_refreshOfficeNote())` call from
/// initState (test 1 finds no request and no note), or putting the note back inside the TEXT-only card
/// (test 2 finds no banner).
const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The engine's own sentences, printed verbatim. They are the host's words, not the screen's.
const String _textNote =
    'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.';
const String _refusedNote =
    'لا يمكن إرسال هذا الملف: لا يوجد مستخرج نصّي لهذه الصيغة، والطابعة لم تعلن أنها تقبلها.';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  var route = 'REFUSED';
  var note = _refusedNote;
  final noteRequests = <String>[];

  setUp(() {
    route = 'REFUSED';
    note = _refusedNote;
    noteRequests.clear();
  });

  /// The screen is one long list and Print is its last child, so the default 800x600 test window
  /// never builds it.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Map<String, dynamic> previewState() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'office',
        'fileName': 'letter.docx',
        'mimeType':
            'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        'sizeBytes': 2048,
        'pageSelectionSupported': false,
        'totalPages': 3,
        'selectedPages': <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': '',
      };

  Future<TolbaBridge> pumpScreen(WidgetTester tester) async {
    useTallViewport(tester);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    addTearDown(() => tester.binding.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
    tester.binding.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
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
          return previewState();
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'letter.docx',
            'mimeType':
                'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
            'pageCount': 3,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{},
          };
        case 'officeRouteNote':
          noteRequests.add('${(call.arguments as Map)['fileName']}');
          return <String, dynamic>{
            'ok': true,
            'note': note,
            'route': route,
          };
        case 'submitPrintPlan':
          return <String, dynamic>{
            'submitted': true,
            'job': <String, dynamic>{'id': 'J1'},
          };
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    // The printer first, the file second: pickPrintSource does not ask for the note, and the printer
    // change had no file to ask about, so nothing has asked for this file's note yet.
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    expect(bridge.officeNote, '', reason: 'nothing may have asked before the screen builds');
    expect(noteRequests, isEmpty, reason: 'nothing may have asked before the screen builds');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: bridge,
          builder: (_, __) => PrintConfirmScreen(
            bridge: bridge,
            setSection: (_) {},
          ),
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  testWidgets('the confirm step asks the host for the note of the file it will send',
      (tester) async {
    final bridge = await pumpScreen(tester);
    expect(noteRequests, contains('letter.docx'),
        reason: 'the screen that sends the job never asked what the format loses');
    expect(bridge.officeNote, _refusedNote,
        reason: 'the answer the screen asked for did not reach the bridge');
  });

  testWidgets('a refusal sentence reaches the last screen before the send',
      (tester) async {
    await pumpScreen(tester);
    expect(find.byKey(const ValueKey('confirm-office-note')), findsOneWidget,
        reason: 'the refusal sentence is shown on the source step only, so this step sends blind');
    final text =
        tester.widget<Text>(find.byKey(const ValueKey('confirm-office-note')));
    expect(text.data, _refusedNote,
        reason: 'the host sentence must be printed as the host wrote it');
  });

  testWidgets('the text route keeps its own card and the note is not printed twice',
      (tester) async {
    route = 'TEXT';
    note = _textNote;
    await pumpScreen(tester);
    expect(find.byKey(const ValueKey('office-text-ask')), findsOneWidget);
    expect(find.byKey(const ValueKey('office-text-engine-note')), findsOneWidget,
        reason: 'the text-ask card prints the engine sentence itself');
    expect(find.byKey(const ValueKey('confirm-office-note')), findsNothing,
        reason: 'the same sentence twice on one screen reads as two different warnings');
  });
}
