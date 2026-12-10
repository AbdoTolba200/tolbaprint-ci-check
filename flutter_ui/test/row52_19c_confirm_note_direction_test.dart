// Row 52.19c (Arabic direction), the confirm step: the refusal banner takes its direction from the
// sentence it prints, not from the screen.
//
// The same defect the source step had, on the last screen before the send: an Arabic refusal drawn on an
// English-locale screen inherited LTR, so its clauses read in reverse and the dash and the full stop sat
// on the wrong side. Nothing clipped, so every test that only asked whether the note appeared passed on
// it - these ask what the paragraph is, and what it says.
//
// What must turn these red: dropping textDirection from the banner Text and letting it inherit the
// screen's Directionality, which is what the head did.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  // The host's real refusal sentence for a .doc: Arabic with four Latin runs inside it.
  const hostArabicNote =
      'مستند Word قديم (DOC) غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة '
      'PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).';
  const hostLatinNote = 'Sent as is. The printer said it accepts this type.';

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

  Future<TolbaBridge> open(WidgetTester tester, String note, {String route = 'REFUSED'}) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    addTearDown(() => tester.binding.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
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
          // No key: the host named the route and its own sentence, so the chain falls back to the
          // sentence, which is the one this test is about.
          return <String, dynamic>{'ok': true, 'note': note, 'route': route};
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
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: bridge,
          builder: (_, __) => PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  Text bannerText(WidgetTester tester) =>
      tester.widget<Text>(find.byKey(const ValueKey('confirm-office-note')));

  testWidgets('the refusal banner draws an Arabic sentence RTL on an English screen', (tester) async {
    await open(tester, hostArabicNote);
    final text = bannerText(tester);
    expect(text.textDirection, TextDirection.rtl,
        reason: 'the sentence is Arabic; inheriting the English screen direction reverses its clauses');
    expect(text.textAlign, TextAlign.start, reason: 'start of its own direction, not a fixed left');
    final drawn = text.data!;
    final stripped = drawn.replaceAll(RegExp('[\u2066-\u2069]'), '');
    expect(stripped, hostArabicNote, reason: 'the banner reworded the host sentence');
    expect('\u2068'.allMatches(drawn).length, 4,
        reason: 'Word, (DOC), PDF and (DOCX/XLSX/PPTX) are four runs to isolate');
    expect('\u2068'.allMatches(drawn).length, '\u2069'.allMatches(drawn).length,
        reason: 'every isolate opens and closes');
  });

  testWidgets('the text-ask card draws an Arabic engine note RTL too', (tester) async {
    // The third place this sentence is drawn. A TEXT route puts the note in the card instead of the
    // banner, and it had the same defect; this is the same rule witnessed on that widget.
    await open(tester, hostArabicNote, route: 'TEXT');
    final text =
        tester.widget<Text>(find.byKey(const ValueKey('office-text-engine-note')));
    expect(text.textDirection, TextDirection.rtl);
    expect(text.textAlign, TextAlign.start);
    final drawn = text.data!;
    expect(drawn.replaceAll(RegExp('[\u2066-\u2069]'), ''), hostArabicNote);
    expect('\u2068'.allMatches(drawn).length, 4);
  });

  testWidgets('the refusal banner leaves a Latin sentence as it is', (tester) async {
    await open(tester, hostLatinNote);
    final text = bannerText(tester);
    expect(text.textDirection, TextDirection.ltr);
    expect(text.data, hostLatinNote,
        reason: 'an LTR sentence has nothing to isolate and must reach the screen untouched');
  });
}
