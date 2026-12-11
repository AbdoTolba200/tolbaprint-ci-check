import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 50.98: the print setup screen reads the saved numeral style, on the two controls the row names -
/// the copies counter and the pages-per-sheet options.
///
/// The row's note was written before the wiring landed and cites lines that no longer exist in that
/// shape (:1104/:1107 and :1306-1316 printing raw numbers). The code reads the style today, through
/// `_copiesText` and `pagesPerSheetLabel(..., formatNumeral: bridge.numeralText)`, and nothing asserted
/// it: the numeral suite covers dashboard, capabilities, history, discovery and the numeral lists, not
/// this screen. So this is the witness the row was missing, not a fix.
///
/// Why both styles are pumped: a test that only asserts the Hindi digits would pass against a screen
/// that hardcoded them. Running the same screen twice with the style changed, and asserting the digits
/// differ, is what proves the screen reads the choice instead of printing a constant.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printer() => {
        'id': 'p1',
        'displayName': 'Office LaserJet',
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'isFavorite': false,
        'isDefault': true,
      };

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 3,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'canSubmit': true,
        // Two modes, so the dropdown has more than one label to read.
        'pagesPerSheetModes': const <int>[2, 4],
        'protocolOptions': [{'id': 'AUTO', 'label': 'Auto'}],
        'paperSizes': [{'id': 'A4', 'label': 'A4'}],
        'colorModes': [{'id': 'AUTO', 'label': 'Auto'}],
        'duplexModes': [{'id': 'SIMPLEX', 'label': 'Simplex'}],
        'qualities': [{'id': 'NORMAL', 'label': 'Normal'}],
        'inputTrays': [{'id': 'AUTO', 'label': 'Auto'}],
        'orientations': [{'id': 'PORTRAIT', 'label': 'Portrait'}],
        'mediaTypes': [{'id': 'Auto', 'label': 'Auto'}],
        'support': {
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
          'pagesPerSheet': 'available',
        },
      };

  Future<TolbaBridge> boot() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': [printer()],
            'jobs': const [],
            'settings': const {},
          };
        case 'getPrintSetupState':
          return setupPayload();
        case 'getLastSuccessfulSettings':
          return null;
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    return bridge;
  }

  /// Every string the setup screen draws, so an assertion cannot pass on text that is off screen.
  Future<List<String>> drawn(WidgetTester tester, NumeralStyle style) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot();
    bridge.numerals.value = style;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();
    final texts = tester
        .widgetList<Text>(find.descendant(
          of: find.byType(PrintSetupScreen),
          matching: find.byType(Text),
        ))
        .map((t) => t.data ?? '')
        .toList();
    bridge.dispose();
    return texts;
  }

  testWidgets('the copies counter is Hindi digits under the Hindi style',
      (tester) async {
    final text = await drawn(tester, NumeralStyle.hindi);
    expect(text.any((t) => t.contains('١')), isTrue,
        reason: 'the copies counter (1) is not in Hindi digits: $text');
    // The pages-per-sheet labels are only in the tree once their dropdown is open, so this file
    // witnesses the counter and leaves that control to the follow-up it is named for below.
  });

  testWidgets('the same counter is a Western digit under the Western style', (tester) async {
    final text = await drawn(tester, NumeralStyle.western);
    expect(text.any((t) => t.contains('١')), isFalse,
        reason: 'a Hindi digit under the Western style means the style is not read: $text');
    expect(text.any((t) => t.endsWith('1')), isTrue,
        reason: 'the copies counter (1) is not a Western digit: $text');
  });

  // Not yet witnessed here, and named so nobody reads this file as covering it: the pages-per-sheet
  // labels reach the tree only when their dropdown is open. The screen does pass the style to them
  // (pagesPerSheetLabel(..., formatNumeral: bridge.numeralText)), but a test that cannot see the label
  // cannot say so. Opening that dropdown is the next step for this row.
}
