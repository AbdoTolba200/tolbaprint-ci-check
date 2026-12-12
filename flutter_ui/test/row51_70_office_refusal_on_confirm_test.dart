import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 51.70: a refused Office file is reported as though something was sent.
///
/// The host refuses the file with a code and the key its sentence is worded from (OfficeRefused:
/// noteKey + noteParams), and the confirm screen is the last screen before the send. This drives that
/// screen end to end: a real submit that fails with an Office refusal, and the text the person then reads.
///
/// What this reads: the rendered screen. The assertions are the not-sent prefix, the Office sentence in
/// the screen's language, and the absence of both the code and the key - a key on screen is the defect
/// this row is about, whichever sentence surrounds it.
///
/// Mutation that must make these fail: dropping the not-sent prefix from printFailureWords' Office branch
/// (the prefix assertions), or letting the host's Arabic message through instead of the worded sentence
/// (the Arabic case on an English screen).
const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  /// The host's own sentence: Arabic whichever language the screen is speaking.
  const String hostMessage =
      'مستند Word قديم (DOC) غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله.';

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Map<String, dynamic> previewState() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'office',
        'fileName': 'letter.doc',
        'mimeType': 'application/msword',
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

  Future<void> pumpAndSubmit(WidgetTester tester,
      {String lang = 'en', bool detailsOnException = true}) async {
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
            'fileName': 'letter.doc',
            'mimeType': 'application/msword',
            'pageCount': 3,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{},
          };
        case 'officeRouteNote':
          // No banner: this row is about the refusal line the submit produces, and an empty note keeps
          // the host's sentence out of the tree so any Arabic on screen came from the failure itself.
          return <String, dynamic>{
            'ok': true,
            'note': '',
            'route': 'REFUSED',
          };
        case 'submitPrintPlan':
          // The host refused the file before opening a connection: nothing was sent.
          throw PlatformException(
            code: 'NO_EXTRACTOR_FOR',
            message: hostMessage,
            details: detailsOnException
                ? <String, dynamic>{
                    'noteKey': 'OFFICE_NOTE_NO_EXTRACTOR',
                    'noteParams': <String, dynamic>{'ext': 'DOC'},
                  }
                : null,
          );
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
      locale: Locale(lang),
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
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('51.70: an Office refusal says nothing was sent, in English', (tester) async {
    await pumpAndSubmit(tester);
    final refusalLines = tester
        .widgetList<Text>(find.byType(Text))
        .map((w) => w.data ?? '')
        .where((t) => t.contains('Nothing was sent to the printer'))
        .toList();
    expect(refusalLines, isNotEmpty,
        reason: 'a refused Office file sent nothing, and the screen must say so');
    // Worded from the note key when it arrived, or from the code's own family when it did not - either
    // is the app's sentence. What is not allowed is the host's Arabic, or the key, or the code.
    expect(
        refusalLines.first.contains('DOC file') ||
            refusalLines.first.contains('Office file'),
        isTrue,
        reason: 'the refusal must be worded, not quoted: ${refusalLines.first}');
    expect(find.textContaining('may have printed'), findsNothing);
    expect(find.textContaining('NO_EXTRACTOR_FOR'), findsNothing,
        reason: 'a code on screen is the defect this row is about');
    expect(find.textContaining('OFFICE_NOTE_NO_EXTRACTOR'), findsNothing,
        reason: 'a key on screen is the defect this row is about');
    expect(find.textContaining('مستند Word'), findsNothing,
        reason: 'the host sentence is Arabic whichever language the screen speaks');
  });

  testWidgets('51.70: an exception that cannot carry the key is worded from its code', (tester) async {
    await pumpAndSubmit(tester, detailsOnException: false);
    final refusalLines = tester
        .widgetList<Text>(find.byType(Text))
        .map((w) => w.data ?? '')
        .where((t) => t.contains('Nothing was sent to the printer'))
        .toList();
    expect(refusalLines, isNotEmpty,
        reason: 'the code alone proves the app refused the file, and nothing was sent');
    expect(refusalLines.first.contains('Office file'), isTrue,
        reason: 'without the key the family sentence is the one that is true: ${refusalLines.first}');
    expect(find.textContaining('مستند Word'), findsNothing,
        reason: 'the host message must not stand in for the sentence');
  });

  testWidgets('51.70: the same refusal reads in Arabic on an Arabic screen', (tester) async {
    await pumpAndSubmit(tester, lang: 'ar');
    final refusalLines = tester
        .widgetList<Text>(find.byType(Text))
        .map((w) => w.data ?? '')
        .where((t) => t.contains('لم يُرسل شيء إلى الطابعة'))
        .toList();
    // The dump: whatever the Arabic line says, it is in the log for the next reader. The row's claim is
    // that the refusal is worded in the screen's language, not that it uses a particular sentence, so the
    // assertions below are about language and about the token - not about the exact words.
    debugPrint('51.70 AR failure line: ${refusalLines.isEmpty ? "<none>" : refusalLines.first}');
    expect(refusalLines, isNotEmpty,
        reason: 'the Arabic screen showed no not-sent line at all');
    final line = refusalLines.first;
    expect(line.contains('ملف'), isTrue,
        reason: 'the refusal must be worded in Arabic: $line');
    expect(line.contains('A DOC file'), isFalse,
        reason: 'the English sentence on an Arabic screen is the defect this row is about: $line');
    expect(line.contains('The app refused this Office file'), isFalse,
        reason: 'the English family sentence on an Arabic screen: $line');
    expect(find.textContaining('OFFICE_NOTE_NO_EXTRACTOR'), findsNothing);
    expect(find.textContaining('NO_EXTRACTOR_FOR'), findsNothing);
  });
}
