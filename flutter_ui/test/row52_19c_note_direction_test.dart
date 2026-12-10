// Row 52.19c (Arabic direction): the host's sentence takes its base direction from itself.
//
// The typography lane read the pixels and found the paragraph drawn LTR on an English-locale screen: text
// starting at the left edge, clauses in reversed order for an Arabic reader, the dash and the full stop on
// the wrong side. Nothing clipped, so every existing test passed on the defect - these assert the direction
// of the paragraph the screen actually builds, not that the text fits.
//
// What must turn these red: dropping textDirection from the note Text and letting it inherit the screen's
// Directionality, which is what the head did.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  // The host's real refusal sentence for a .doc: Arabic with four Latin runs inside it, which is the string
  // the direction defect was found on.
  const hostArabicNote =
      'مستند Word قديم (DOC) غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة '
      'PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).';
  const hostLatinNote = 'Sent as is. The printer said it accepts this type.';

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> officePreview() => {
        'hasSource': true,
        'previewKind': 'xlsx',
        'fileName': 'q3.xlsx',
        'mimeType': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'sizeBytes': 4096,
        'pageSelectionSupported': false,
        'totalPages': 0,
        'selectedPages': const <int>[],
        'pageRange': '',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': 'ok',
        'known': true,
      };

  void setHandler(String note) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {
              'id': 'p1',
              'displayName': 'Office HP',
              'model': 'Laser 400',
              'onlineState': 'ONLINE',
              'readinessState': 'READY',
            }
          ],
          'jobs': const <Map<String, dynamic>>[],
          'settings': const <String, dynamic>{},
          'preview': officePreview(),
        };
      }
      if (call.method == 'getPreviewState') return officePreview();
      if (call.method == 'officeRouteNote') {
        // REFUSED, so the app has no sentence of its own for the route and the host's own words are what
        // the step draws - which is the case the direction defect was found in.
        return {'ok': true, 'route': note.isEmpty ? 'NOT_OFFICE' : 'REFUSED', 'note': note};
      }
      return null;
    });
  }

  /// The screen speaks English, which is the case the defect was found in: an Arabic sentence on an
  /// English screen used to inherit the screen's LTR base.
  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: AnimatedBuilder(
            animation: bridge,
            builder: (context, _) => PrintSourceScreen(
              bridge: bridge,
              setSection: (AppSection _) {},
            ),
          ),
        ),
      );

  // Returns the bridge so each test can dispose it inside its own body: bootstrap() starts the
  // bridge's poll Timer, and the binding checks for pending timers before tearDown runs.
  Future<TolbaBridge> open(WidgetTester tester, String note) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    setHandler(note);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    // The note is the route for a printer, so one has to be chosen or the screen never asks.
    bridge.selectPrinter('p1');
    await tester.pumpWidget(harness(bridge));
    // The note is asked for in a post-frame callback, so the frames after the first are the ones that
    // carry it; the bridge polls on a Timer, so this pumps rather than settling.
    for (var i = 0; i < 6; i++) {
      await tester.pump(const Duration(milliseconds: 120));
    }
    return bridge;
  }

  Text noteText(WidgetTester tester) =>
      tester.widget<Text>(find.byKey(const ValueKey('source-support-message')));

  test('the helper reads the direction from the first strong character', () {
    expect(bidiDirectionOf(hostArabicNote), TextDirection.rtl);
    expect(bidiDirectionOf(hostLatinNote), TextDirection.ltr);
    expect(bidiDirectionOf(''), TextDirection.ltr);
  });

  testWidgets('an Arabic host sentence is drawn RTL on an English screen', (tester) async {
    final bridge = await open(tester, hostArabicNote);
    final text = noteText(tester);
    expect(text.textDirection, TextDirection.rtl,
        reason: 'the sentence is Arabic; inheriting the English screen direction reverses its clauses');
    expect(text.textAlign, TextAlign.start,
        reason: 'start of its own direction, not a fixed left');
    // And the screen still prints the host's sentence rather than one of its own: the drawn text minus the
    // bidi isolates is the host string, character for character.
    final drawn = text.data!;
    final stripped = drawn.replaceAll(RegExp('[\u2066-\u2069]'), '');
    expect(stripped, hostArabicNote, reason: 'the screen reworded the host sentence');
    expect(drawn.length - stripped.length, greaterThan(0),
        reason: 'the Latin runs inside an Arabic sentence must be isolated');
    // The helper isolates with FIRST STRONG ISOLATE (U+2068) and closes with POP DIRECTIONAL
    // ISOLATE (U+2069). Four Latin runs are inside this sentence, so four of each.
    expect('\u2068'.allMatches(drawn).length, '\u2069'.allMatches(drawn).length,
        reason: 'every isolate opens and closes');
    expect('\u2068'.allMatches(drawn).length, 4,
        reason: 'Word, (DOC), PDF and (DOCX/XLSX/PPTX) are four runs to isolate');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('a Latin host sentence keeps the screen direction', (tester) async {
    final bridge = await open(tester, hostLatinNote);
    expect(noteText(tester).textDirection, TextDirection.ltr);
    expect(noteText(tester).data, hostLatinNote,
        reason: 'an LTR sentence has nothing to isolate and must reach the screen untouched');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });
}
