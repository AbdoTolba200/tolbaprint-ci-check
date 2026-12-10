import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_readiness.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// Row 50.85 / 50.89: the Office note the host NAMES reaches the screen in the app's own language.
///
/// The host sends the sentence in Arabic prose and, beside it, `noteKey` and `noteParams`. These tests drive
/// the real bridge and the real screens:
///  * a key travels -> the screen words it (the text-ask card, and the refusal banner the confirm step shows
///    for a route that is not TEXT);
///  * no key travels -> the host's own sentence, verbatim;
///  * a replayed outcome (the recorded answer for a printer and file) is worded like a live one;
///  * on the SOURCE step a key leaves the step its own support sentence, because that step has no card body
///    under the note and the support sentence is the only account of what the format loses there.
///
/// The mutation that must make these fail: `_officeNoteLine` returning `widget.bridge.officeNote` (the keyed
/// tests then read the host's Arabic), or the source step dropping its support sentence.
const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

const String _hostTextNote =
    'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.';
const String _hostNoExtractorNote =
    'مستند Word قديم (DOC) غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).';

/// The drawn text with the display-only isolate marks removed.
///
/// 52.19c: an Arabic sentence is drawn with FIRST STRONG ISOLATE ... POP DIRECTIONAL ISOLATE around each
/// Latin run, so "Word" and "(DOC)" keep their order inside a right-to-left line. Those marks are display
/// only - the helper's own contract says never to use the isolated string as a key, a copy or a value - so
/// "shown verbatim" has to mean: the same characters the host sent, plus nothing but the marks.
String withoutIsolates(String drawn) => drawn.replaceAll(RegExp('[\u2066-\u2069]'), '');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  var route = 'TEXT';
  var note = _hostTextNote;
  var noteKey = 'OFFICE_NOTE_TEXT';
  var noteParams = <String, dynamic>{};
  var replay = false;

  setUp(() {
    route = 'TEXT';
    note = _hostTextNote;
    noteKey = 'OFFICE_NOTE_TEXT';
    noteParams = <String, dynamic>{};
    replay = false;
  });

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

  Future<TolbaBridge> bootBridge(WidgetTester tester) async {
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
          return <String, dynamic>{
            'ok': true,
            'note': note,
            'route': route,
            // The host sends these only when it has a key; an older host sends neither.
            if (noteKey.isNotEmpty) 'noteKey': noteKey,
            if (noteParams.isNotEmpty) 'noteParams': noteParams,
            // A recorded outcome carries the fields it was stored with.
            if (replay) 'promised': route,
            if (replay) 'promisedProtocol': 'IPP',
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
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    // The note is asked for here: whether a screen fetches it is row 50.89's question, not this file's.
    await bridge.refreshOfficeNote('letter.docx');
    return bridge;
  }

  Future<TolbaBridge> pumpConfirm(WidgetTester tester) async {
    final bridge = await bootBridge(tester);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: bridge,
          builder: (_, __) =>
              PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  Future<TolbaBridge> pumpSource(WidgetTester tester) async {
    final bridge = await bootBridge(tester);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: bridge,
          builder: (_, __) =>
              PrintSourceScreen(bridge: bridge, setSection: (AppSection _) {}),
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  testWidgets('the bridge keeps the key and the values the host sent',
      (tester) async {
    noteKey = 'OFFICE_NOTE_NO_EXTRACTOR';
    noteParams = <String, dynamic>{'ext': 'DOC'};
    final bridge = await pumpSource(tester);
    expect(bridge.officeNoteKey, 'OFFICE_NOTE_NO_EXTRACTOR');
    expect(bridge.officeNoteParams, <String, String>{'ext': 'DOC'});
  });

  testWidgets('a keyed note reaches the confirm card in the app language',
      (tester) async {
    final bridge = await pumpConfirm(tester);
    expect(bridge.officeNoteKey, 'OFFICE_NOTE_TEXT',
        reason: 'the bridge dropped the key the host sent');
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('office-text-engine-note')))
        .data;
    expect(shown, OfficeNoteText.textEn,
        reason: 'the confirm card printed the host sentence instead of wording the key');
    expect(shown, isNot(contains('الطابعة')),
        reason: 'the host Arabic reached an English screen');
  });

  testWidgets('a note with no key is shown verbatim, not invented', (tester) async {
    noteKey = '';
    route = 'REFUSED';
    note = _hostNoExtractorNote;
    final bridge = await pumpConfirm(tester);
    expect(bridge.officeNoteKey, '');
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('confirm-office-note')))
        .data;
    expect(withoutIsolates(shown!), _hostNoExtractorNote,
        reason: 'with no key the host sentence is the only sentence there is');
    expect(shown.length - withoutIsolates(shown).length, greaterThan(0),
        reason: 'the Latin runs inside this Arabic sentence are isolated, so the marks are the only '
            'difference between what the host sent and what is drawn');
  });

  testWidgets('a keyed refusal is worded on the confirm banner, with the format',
      (tester) async {
    // The banner is the case that reaches the last screen before a send that will refuse the file.
    route = 'REFUSED';
    note = _hostNoExtractorNote;
    noteKey = 'OFFICE_NOTE_NO_EXTRACTOR';
    noteParams = <String, dynamic>{'ext': 'DOC'};
    await pumpConfirm(tester);
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('confirm-office-note')))
        .data;
    expect(shown, OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_EXTRACTOR', {'ext': 'DOC'}));
    expect(shown, contains('DOC'));
    expect(shown, isNot(contains('مستند')));
  });

  testWidgets('a replayed outcome is worded like a live one', (tester) async {
    replay = true;
    final bridge = await pumpConfirm(tester);
    expect(bridge.officeNoteKey, 'OFFICE_NOTE_TEXT');
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('office-text-engine-note')))
        .data;
    expect(shown, OfficeNoteText.textEn);
  });

  testWidgets('a keyed note leaves the source step its own support sentence',
      (tester) async {
    route = 'REFUSED';
    note = _hostNoExtractorNote;
    noteKey = 'OFFICE_NOTE_NO_EXTRACTOR';
    noteParams = <String, dynamic>{'ext': 'DOC'};
    await pumpSource(tester);
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('source-support-message')))
        .data;
    final own = DocumentSupportCheck.check(
      'letter.docx',
      'en',
      documentFormats: const <String>[],
      mimeType:
          'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    ).message;
    expect(shown, own,
        reason: 'the source step lost the sentence that names what the format loses');
    expect(shown, isNot(contains('مستند')));
  });

  testWidgets('a source note with no key is shown verbatim', (tester) async {
    route = 'REFUSED';
    note = _hostNoExtractorNote;
    noteKey = '';
    await pumpSource(tester);
    final shown = tester
        .widget<Text>(find.byKey(const ValueKey('source-support-message')))
        .data;
    expect(withoutIsolates(shown!), _hostNoExtractorNote);
    expect(shown.length - withoutIsolates(shown).length, greaterThan(0),
        reason: 'the isolate marks are the only difference the screen makes to the host sentence');
  });
}
