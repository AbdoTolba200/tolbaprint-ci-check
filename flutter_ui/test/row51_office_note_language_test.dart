import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 51.x: the office note speaks the app's language, and nothing else does.
///
/// The changed-route note was the one case with no key: the host composed the sentence in Arabic and the
/// screen had nothing to word, so an English screen read Arabic at the line that explains what happened to
/// the document. The host now sends OFFICE_NOTE_ROUTE_CHANGED with the two routes and the two protocols as
/// values, and this test is the row's own claim: in an English UI, no Arabic character is on screen at all -
/// not that one expected English string is present, but that nothing Arabic is drawn anywhere.
///
/// Mutation that must make it fail: give the changed-route note no key (the Arabic sentence is drawn and the
/// scan finds Arabic), or word the key with the Arabic template on an English screen (same).
const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The engine's own sentence, printed verbatim. It is the host's words, not the screen's, and the point of
/// the scan below is that none of it is drawn on an English screen.
const String _refusedNote =
    'لا يمكن إرسال هذا الملف: لا يوجد مستخرج نصّي لهذه الصيغة، والطابعة لم تعلن أنها تقبلها.';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  var route = 'NATIVE';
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
          // The shape the host now answers a changed route with: the Arabic sentence it composes for the
          // job record, beside the key and the four values the screen words.
          return <String, dynamic>{
            'ok': true,
            'note': note,
            'route': route,
            'noteKey': 'OFFICE_NOTE_ROUTE_CHANGED',
            'noteParams': <String, dynamic>{
              'promised': 'TEXT',
              'actual': 'NATIVE',
              'promisedProtocol': 'RAW_9100',
              'actualProtocol': 'IPP',
            },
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

  /// Every character the screen draws, for the language scan: a plain Text's data, and a Text.rich's
  /// spans, because a note drawn as spans would otherwise be invisible to a scan that only read `data`.
  String drawnText(WidgetTester tester) => tester
      .widgetList<Text>(find.byType(Text))
      .map((w) => w.data ?? w.textSpan?.toPlainText() ?? '')
      .join('\n');

  testWidgets('51.x: an English UI shows the changed-route note in English and no Arabic at all',
      (tester) async {
    await pumpScreen(tester);
    final drawn = drawnText(tester);
    expect(drawn.contains('The print route changed'), isTrue,
        reason: 'the key the host sent must be worded on screen: $drawn');
    expect(RegExp(r'[\u0600-\u06FF]').hasMatch(drawn), isFalse,
        reason: 'an English screen drew Arabic somewhere: $drawn');
    // The values are the useful part, so they must survive the wording.
    expect(drawn.contains('TEXT') && drawn.contains('NATIVE'), isTrue);
    expect(drawn.contains('RAW_9100') && drawn.contains('IPP'), isTrue);
    // And never the key itself.
    expect(drawn.contains('OFFICE_NOTE_ROUTE_CHANGED'), isFalse);
  });
}
