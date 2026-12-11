import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 50.98: the print setup screen reads the saved numeral style.
///
/// What this witnesses, and how far:
///  - the copies counter draws Hindi digits under the Hindi style and none under the Western one, on the
///    real screen with a mocked host - the two runs are what proves the screen reads the choice rather
///    than printing a constant;
///  - the pages-per-sheet labels are built by pagesPerSheetLabel with the bridge's own formatter, and
///    that function turns 4 into ٤ when handed it. This is the function the screen calls at
///    print_setup_screen.dart:1332 with `formatNumeral: widget.bridge.numeralText`.
///
/// The menu is opened by tapping the field, and the open is asserted by name first: an unopened menu and a
/// screen drawing the wrong digits look identical in the tree, which is the trap that cost this row two
/// rounds. One harness detail is worth keeping: the mocked host must echo the style back when it saves it,
/// because the bridge treats a different answer as a failed save and reverts - answering without the echo
/// is what made an earlier version of this file read the menu under the Western style.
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

  /// A bridge whose host answers the numeral style it is asked for, as the shipped host does.
  Future<TolbaBridge> boot(NumeralStyle style) async {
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
        case 'getNumeralStyle':
          return {
            'ok': true,
            'numeralStyle': style == NumeralStyle.hindi ? 'arabicIndic' : 'western',
          };
        case 'setNumeralStyle':
          // The host echoes the style it saved, and the bridge treats a different answer as a failed
          // save and reverts. Answering without the echo made choose() revert to Western - which is
          // what made an earlier version of this file read the menu under the wrong style.
          return {
            'ok': true,
            'numeralStyle': style == NumeralStyle.hindi ? 'arabicIndic' : 'western',
          };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    return bridge;
  }

  /// Every string the screen draws, with the style the host answered with already chosen.
  ///
  /// [openPagesPerSheet] taps the pages-per-sheet field so its menu draws; an open menu lives in an
  /// overlay, so the reading then covers the whole tree rather than the screen's subtree.
  Future<List<String>> drawn(WidgetTester tester, NumeralStyle style, {bool openPagesPerSheet = false}) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = await boot(style);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pumpAndSettle();
    if (openPagesPerSheet) {
      final control = find.byWidgetPredicate((w) {
        final key = w.key;
        return key is ValueKey<String> && key.value.startsWith('setup-option-pagesPerSheet-');
      });
      expect(control, findsOneWidget, reason: 'the pages-per-sheet control is not on the screen');
      await tester.tap(find.descendant(of: control, matching: find.byType(Text)).first);
      await tester.pumpAndSettle();
      // A tap that did not open the menu would leave a tree that looks exactly like a screen drawing
      // the wrong digits, so the open is asserted by name before any digit is read.
      final opened = tester
          .widgetList<Text>(find.byType(Text))
          .map((t) => t.data ?? '')
          .where((t) => t.contains('صفحتان') || t.contains('pages per sheet'))
          .length;
      expect(opened, greaterThan(0),
          reason: "the pages-per-sheet menu did not open, so no digit below can be read as the screen's");
    }
    final scope = openPagesPerSheet
        ? find.byType(Text)
        : find.descendant(of: find.byType(PrintSetupScreen), matching: find.byType(Text));
    final texts = tester.widgetList<Text>(scope).map((t) => t.data ?? '').toList();
    bridge.dispose();
    return texts;
  }

  testWidgets('the copies counter and the pages-per-sheet menu are Hindi digits', (tester) async {
    final text = await drawn(tester, NumeralStyle.hindi, openPagesPerSheet: true);
    expect(text.any((t) => t.contains('١')), isTrue,
        reason: 'the copies counter (1) is not in Hindi digits: $text');
    expect(text.any((t) => t.contains('٤')), isTrue,
        reason: 'the four-page entry is not in Hindi digits: $text');
    // Two pages is the Arabic dual word, so that entry carries no digit in either style.
    expect(text.any((t) => t.contains('صفحتان')), isTrue,
        reason: 'the two-page entry is not the Arabic dual: $text');
  });

  testWidgets('the same two controls are Western digits under the Western style', (tester) async {
    final text = await drawn(tester, NumeralStyle.western, openPagesPerSheet: true);
    expect(text.any((t) => t.contains('١')), isFalse,
        reason: 'a Hindi digit under the Western style means the style is not read: $text');
    expect(text.any((t) => t.endsWith('1')), isTrue,
        reason: 'the copies counter (1) is not a Western digit: $text');
    expect(text.any((t) => t.contains('4')), isTrue,
        reason: 'the four-page entry is not a Western digit: $text');
  });

  test('the pages-per-sheet label turns its number into the chosen style', () {
    // The screen hands this function the bridge's formatter (print_setup_screen.dart:1332), so the
    // label is the last place the digits can be lost on the way to the dropdown.
    final hindi = pagesPerSheetLabel('ar', 4,
        formatNumeral: (s) => applyNumerals(s, NumeralStyle.hindi));
    final western = pagesPerSheetLabel('ar', 4,
        formatNumeral: (s) => applyNumerals(s, NumeralStyle.western));
    expect(hindi.contains('٤'), isTrue, reason: 'Hindi style label: $hindi');
    expect(hindi.contains('4'), isFalse, reason: 'Hindi style label kept a Western digit: $hindi');
    expect(western.contains('4'), isTrue, reason: 'Western style label: $western');
    expect(western.contains('٤'), isFalse, reason: 'Western style label kept a Hindi digit: $western');
    // Two pages is the Arabic dual word, so its entry carries no digit in either style.
    expect(pagesPerSheetLabel('ar', 2,
            formatNumeral: (s) => applyNumerals(s, NumeralStyle.hindi)),
        contains('صفحتان'));
  });
}
