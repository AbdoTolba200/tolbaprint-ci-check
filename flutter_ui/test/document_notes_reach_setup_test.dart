import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/host_message_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// The reader's notes reach the screen, worded, and the deck says what the app did to it.
///
/// The host has always composed these notes - "عدد الشرائح: 4. لا تُرسم الشرائح كصور." among them - put them in
/// documentFacts.notes, and the Dart parsed them and drew none of them. So a deck converted to one image per slide was
/// converted silently, and the one sentence that explained it said the opposite of what the pipeline did.
///
/// What this covers: the notes the app can word, on the real setup screen, in Arabic and in English, including the
/// deck's count and its pictures caveat, and the preview's format note; and that a note this build has no words for is
/// not drawn at all, so no Arabic sentence lands on an English screen.
/// What it does not cover: the host's other reader notes (the PDF diagnostics), which are not worded yet and so stay
/// unrendered; and the pictures themselves, which the renderer does not draw yet.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

const String _deckNote = 'عدد الشرائح: 4، منها 1 مخفية. وتُطبع كصور، كل شريحة صفحة، والصور داخل الشرائح لا تُرسم بعد.';
const String _notConvertedNote = 'عدد الشرائح: 2. لا تُرسم الشرائح كصور.';
const String _unknownNote = 'الصفحة 3: مقاس غير معروف (595×842 نقطة).';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  group('the words', () {
    test('the deck note is worded in both languages, with its counts and its caveat', () {
      expect(documentNoteText('ar', _deckNote), _deckNote);
      expect(
          documentNoteText('en', _deckNote),
          'Slides: 4 (1 hidden). Each slide is printed as an image on its own page, and the pictures inside the '
          'slides are not drawn yet.');
      // The tail follows the conversion: a deck that was not converted says so, and claims nothing about images.
      expect(documentNoteText('en', _notConvertedNote), 'Slides: 2. The slides are not drawn as images.');
    });

    test('a note this build cannot word has no words, rather than the host sentence', () {
      expect(documentNoteText('ar', _unknownNote), isNull);
      expect(documentNoteText('en', _unknownNote), isNull);
      expect(documentNoteText('en', ''), isNull);
    });
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
        'id': 'p1',
        'displayName': 'Office HP',
        'vendor': 'HP',
        'model': 'M404',
        'onlineState': 'online',
        'readinessState': 'ready',
        'connectionKind': 'lan',
        'primaryProtocol': 'IPP',
        'ipAddress': '10.0.0.5',
      };

  Map<String, dynamic> previewPayload({required bool withUnknownNote}) => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'deck.pptx',
        'mimeType': 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
        'sizeBytes': 4096,
        'pageSelectionSupported': false,
        'totalPages': 4,
        'selectedPages': const <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': '',
        'formatNote': 'عرض شرائح: تُرسم كل شريحة كصورة على صفحة مستقلة، والصور داخل الشرائح لا تُرسم بعد.',
        'documentFacts': <String, dynamic>{
          'readable': true,
          'kind': 'SLIDES',
          'totalPages': 4,
          'pageSizes': <String>['A4'],
          'colourNeed': true,
          'duplexRelevant': true,
          'notes': <String>[_deckNote, if (withUnknownNote) _unknownNote],
        },
      };

  Future<TolbaBridge> pumpSetup(WidgetTester tester, String locale, {required bool withUnknownNote}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'getPreviewState':
          return previewPayload(withUnknownNote: withUnknownNote);
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'deck.pptx',
            'mimeType': 'application/pdf',
            'pageCount': 4,
            'pageRange': 'All',
            'supportsPageSelection': false,
            'support': <String, dynamic>{'pageRange': 'unsupported'},
            'defaults': <String, dynamic>{'copies': 1},
            'warnings': const <String>[],
            'canSubmit': true,
          };
        default:
          return null;
      }
    });
    tester.view.physicalSize = const Size(900, 3600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await bridge.refreshPreviewState(silent: true);
    bridge.selectPrinter('p1');
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    return bridge;
  }

  testWidgets('the Arabic setup screen says the deck is drawn as images, and says the pictures are not', (tester) async {
    final bridge = await pumpSetup(tester, 'ar', withUnknownNote: false);
    expect(find.text(_deckNote), findsOneWidget,
        reason: 'the note that explains the conversion must reach the screen');
    // Two lines carry the caveat here - the deck note and the preview's format note - so this counts widgets, not one.
    expect(find.textContaining('والصور داخل الشرائح لا تُرسم بعد'), findsWidgets,
        reason: 'and it must say what was not drawn');
    expect(find.textContaining('عرض شرائح: تُرسم كل شريحة'), findsOneWidget,
        reason: 'the preview format note is parsed and worded too');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('the English screen words them in English, and never shows the host Arabic note', (tester) async {
    final bridge = await pumpSetup(tester, 'en', withUnknownNote: true);
    expect(
        find.text('Slides: 4 (1 hidden). Each slide is printed as an image on its own page, and the pictures inside '
            'the slides are not drawn yet.'),
        findsOneWidget);
    expect(find.textContaining('Slides: each slide is printed as an image'), findsOneWidget);
    // The note this build cannot word is not drawn at all: no Arabic sentence on the English screen.
    expect(find.textContaining('مقاس غير معروف'), findsNothing,
        reason: 'an unworded note must be left out, not shown in the other language');
    expect(find.textContaining('عدد الشرائح'), findsNothing);
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });
}
