import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// The pages-per-sheet picker, opened and read.
///
/// What these tests prove: every entry of the picker says what it counts ("4 صفحات في الورقة",
/// "4 pages per sheet") instead of offering a bare digit, in the language on screen and with the
/// Arabic plural the number takes, and the digits follow the app's numeral style.
///
/// What they do not prove: that the Arabic reads naturally to a native reader, and that the label
/// is not clipped at a narrow width - that is the render, not a test.
///
/// Labels are compared with the bidi isolate characters stripped, because the screen wraps every
/// entry in BidiText, which isolates the Latin run inside an Arabic line. The isolate is the
/// reason the rendered line reads "4 صفحات" and not "صفحات 4", so it is asserted rather than
/// tolerated: an Arabic entry whose digit is not isolated would paint in the wrong place.
///
/// Bridge mocking follows the idiom in print_setup_screen_test.dart: a mock MethodChannel handler
/// plus a real TolbaBridge bootstrapped from fixture payloads. The bridge owns a polling timer, so
/// it is disposed inside the test body.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const arabicLabel = 'صفحات لكل ورقة';
  const englishLabel = 'Pages per sheet';
  const isolate = '\u2068';

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> previewPayload() => {
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'pageSelectionSupported': true,
        'totalPages': 10,
        'selectedPages': [1, 2],
        'pageRange': '1-2',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': 'PDF preview ready',
        'technicalMessage': 'ok',
      };

  /// The printer advertises 1, 2, 4 and 16 pages per sheet, which is every Arabic plural the
  /// picker has to word: the single, the pair, the few and the many.
  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-2',
        'selectedPages': [1, 2],
        'supportsPageSelection': true,
        'pagesPerSheetModes': [1, 2, 4, 16],
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'duplexModes': [
          {'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': [
          {'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': [
          {'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': [
          {'id': 'Auto', 'label': 'Auto'},
        ],
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': {
          'protocol': 'AUTO',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'AUTO',
          'quality': 'NORMAL',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'scalingMode': 'Fit',
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  void setHandler() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [printerMap()],
            'jobs': const [],
            'settings': const {},
            'preview': previewPayload(),
          };
        case 'getPreviewState':
          return previewPayload();
        case 'getPrintSetupState':
          return setupPayload();
        default:
          return null;
      }
    });
  }

  Future<TolbaBridge> bootstrappedBridge() async {
    setHandler();
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  Widget harness(TolbaBridge bridge, String language) => MaterialApp(
        locale: Locale(language),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(900, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  String plain(String s) => s.replaceAll(RegExp('[\u2066-\u2069]'), '');

  /// A Text whose visible characters are exactly [s], whatever isolates it carries.
  Finder plainText(String s) =>
      find.byWidgetPredicate((w) => w is Text && plain(w.data ?? '') == s);

  /// The pages-per-sheet field, found by the label it carries rather than by a key that holds a
  /// payload signature: the test should not have to know how the field is keyed.
  ///
  /// The label is a widget now (fieldLabel, so its line box fits Cairo's Arabic), not labelText, so
  /// it is read from the decoration's label; the finder still matches the words the label carries.
  Finder pagesPerSheetField(String label) => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> &&
      w.decoration.label is Text &&
      (w.decoration.label! as Text).data == label);

  Set<String> visibleStrings(WidgetTester tester) => tester
      .widgetList<Text>(find.byType(Text))
      .map((t) => plain(t.data ?? ''))
      .where((s) => s.isNotEmpty)
      .toSet();

  /// Opens the picker and returns only what opening it added: the entries themselves.
  Future<Set<String>> openPicker(WidgetTester tester, String label) async {
    final field = pagesPerSheetField(label);
    expect(field, findsOneWidget, reason: 'the pages-per-sheet picker is on the setup screen');
    final before = visibleStrings(tester);
    await tester.tap(field);
    await tester.pumpAndSettle();
    return visibleStrings(tester).difference(before);
  }

  testWidgets('the picker counts pages in Arabic, with the plural the number takes',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge, 'ar'));
    await tester.pumpAndSettle();
    final entries = await openPicker(tester, arabicLabel);

    expect(entries, contains('صفحة واحدة في الورقة'));
    expect(entries, contains('صفحتان في الورقة'));
    expect(entries, contains('4 صفحات في الورقة'));
    expect(entries, contains('16 صفحة في الورقة'));

    // No entry is a number on its own any more. That bare digit is the defect: under a field
    // labelled pages per sheet it counted something the user had to guess.
    for (final e in entries) {
      expect(e, isNot(matches(RegExp(r'^\d+$'))), reason: 'a count with no noun: $e');
    }

    // Arabic entries are Arabic, and the digit inside one is isolated so it keeps its place.
    final arabicEntries = entries.where((e) => e.contains('في الورقة'));
    expect(arabicEntries, isNotEmpty);
    for (final e in arabicEntries) {
      expect(e, isNot(matches(RegExp(r'[A-Za-z]'))), reason: 'Latin letters in an Arabic entry: $e');
    }
    final withDigit = tester
        .widgetList<Text>(find.byType(Text))
        .where((t) => plain(t.data ?? '').contains('صفحات في الورقة') && (t.data ?? '').contains('4'));
    expect(withDigit, isNotEmpty);
    expect(withDigit.first.data, contains(isolate),
        reason: 'the digit is isolated inside the Arabic line, or it paints on the wrong side');

    // Where the digit actually paints, not only that it is isolated. Arabic reads right to left, so a
    // count that comes first in the sentence sits at the right end of the line; a leading number that
    // ends up at the left end has been reordered, and the line reads "صفحات ... 4".
    final painted = tester.renderObject<RenderParagraph>(find.byWidgetPredicate(
        (w) => w is Text && plain(w.data ?? '') == '4 صفحات في الورقة'));
    final display = painted.text.toPlainText();
    final digitAt = display.indexOf('4');
    final arabicAt = display.indexOf('ص');
    expect(digitAt, greaterThanOrEqualTo(0));
    expect(arabicAt, greaterThan(digitAt));
    final digitBox = painted
        .getBoxesForSelection(TextSelection(baseOffset: digitAt, extentOffset: digitAt + 1))
        .first;
    final arabicBox = painted
        .getBoxesForSelection(TextSelection(baseOffset: arabicAt, extentOffset: arabicAt + 1))
        .first;
    expect(digitBox.left, greaterThan(arabicBox.left),
        reason: 'the count is read first, so it paints at the right end of the RTL line');
    bridge.dispose();
  });

  testWidgets('the picker counts pages in English, and says nothing in Arabic',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge, 'en'));
    await tester.pumpAndSettle();
    final entries = await openPicker(tester, englishLabel);

    expect(entries, contains('1 page per sheet'));
    expect(entries, contains('2 pages per sheet'));
    expect(entries, contains('4 pages per sheet'));
    expect(entries, contains('16 pages per sheet'));
    expect(entries.where((e) => e.contains('في الورقة')), isEmpty,
        reason: 'an English screen shows no Arabic from the picker');
    for (final e in entries) {
      expect(e, isNot(matches(RegExp(r'^\d+$'))), reason: 'a count with no noun: $e');
    }
    bridge.dispose();
  });

  testWidgets('the count follows the numeral style the user saved', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');
    bridge.numerals.value = NumeralStyle.hindi;

    await tester.pumpWidget(harness(bridge, 'ar'));
    await tester.pumpAndSettle();
    final entries = await openPicker(tester, arabicLabel);

    expect(entries, contains('٤ صفحات في الورقة'));
    expect(entries, contains('١٦ صفحة في الورقة'));
    expect(entries, isNot(contains('4 صفحات في الورقة')));
    bridge.dispose();
  });

  testWidgets('choosing a count keeps it on the field as the same words', (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge, 'ar'));
    await tester.pumpAndSettle();
    await openPicker(tester, arabicLabel);

    await tester.tap(plainText('4 صفحات في الورقة').last);
    await tester.pumpAndSettle();

    // The closed field shows the entry that was chosen, not the digit it stands for.
    expect(plainText('4 صفحات في الورقة'), findsOneWidget);
    expect(bridge.printDraft['pagesPerSheet'], 4);
    bridge.dispose();
  });
}
