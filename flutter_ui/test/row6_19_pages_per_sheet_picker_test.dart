import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// 6.19: the pages-per-sheet picker offers what the printer advertised, and nothing else.
///
/// The values come from the payload (`pagesPerSheetModes`, built from the printer's own
/// number-up-supported), never from a list in the screen. Three things are asserted here:
///  - the offered values are the payload's, so a printer that advertised only 1 and 2 is not
///    offered 4;
///  - picking one puts that number in the draft, which is what the submit map is built from;
///  - a printer that advertised nothing gets no control at all - not a disabled one, and not a
///    dropdown holding a single entry that says "not supported".
///
/// What this does not prove: that the host builds the list from a real printer report (the Kotlin
/// IppLayoutCapabilities tests own that), or that a printer obeys the number-up value it accepted.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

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

  Map<String, dynamic> setupPayload({List<int>? pagesPerSheetModes}) {
    List<Map<String, String>> opts(List<String> ids) => [for (final i in ids) {'id': i, 'label': i}];
    return {
      'fileName': 'report.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 10,
      'pageRange': '1-2',
      'selectedPages': [1, 2],
      'supportsPageSelection': true,
      'protocolOptions': opts(['AUTO', 'IPP']),
      'paperSizes': opts(['A4']),
      'colorModes': opts(['AUTO']),
      'duplexModes': opts(['SIMPLEX']),
      'qualities': opts(['NORMAL']),
      'inputTrays': opts(['AUTO', 'tray-1']),
      'orientations': opts(['PORTRAIT']),
      'mediaTypes': opts(['Auto']),
      'scalingModes': const <String>[],
      // The host's field, exactly as the Kotlin payload builds it. A null means the key is absent,
      // which is the printer that advertised nothing.
      if (pagesPerSheetModes != null) 'pagesPerSheetModes': pagesPerSheetModes,
      if (pagesPerSheetModes != null) 'pagesPerSheetAvailability': 'AVAILABLE',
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
  }

  TolbaBridge? setupBridge;

  Future<void> pumpSetup(WidgetTester tester, {List<int>? pagesPerSheetModes}) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const [],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPrintSetupState') {
        return setupPayload(pagesPerSheetModes: pagesPerSheetModes);
      }
      return null;
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: Builder(
          builder: (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    setupBridge?.dispose();
    setupBridge = null;
  }

  Finder fieldFinder(String optionKey) => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> &&
      w.key is ValueKey<String> &&
      (w.key as ValueKey<String>).value.startsWith('setup-option-$optionKey-'));

  /// The ids the n-up field offers, read as data rather than from rendered menu entries.
  List<String> offered(WidgetTester tester) {
    final button = find.descendant(
      of: fieldFinder('pagesPerSheet'),
      matching: find.byType(DropdownButton<String>),
    );
    expect(button, findsOneWidget);
    final items = tester.widget<DropdownButton<String>>(button).items ?? const <DropdownMenuItem<String>>[];
    return [for (final i in items) i.value!];
  }

  testWidgets('Row6_19ThePickerOffersThePayloadValuesAndNotFour', (tester) async {
    await pumpSetup(tester, pagesPerSheetModes: const [1, 2]);
    // The first entry is the screen's own "printer default", which never reaches the wire. The rest
    // are the payload's values in the order the host sent them.
    expect(offered(tester), ['DEFAULT', '1', '2']);
    // The point of the test: 4 is a number this printer never advertised, so it is not on the list.
    expect(offered(tester).contains('4'), isFalse);
    await finish(tester);
  });

  testWidgets('Row6_19PickingTwoPutsTwoInTheDraft', (tester) async {
    await pumpSetup(tester, pagesPerSheetModes: const [1, 2]);
    // Nothing chosen yet: the draft carries no sheet count, which is the printer's own default.
    expect(setupBridge!.printDraft['pagesPerSheet'], isNull);

    await tester.tap(fieldFinder('pagesPerSheet'));
    await tester.pumpAndSettle();
    // The entry now carries its own noun ("صفحتان في الورقة", row 50.x pages-per-sheet labels), so it
    // is no longer a bare digit: tap the entry by the label the screen itself builds for that count.
    await tester.tap(find.text(pagesPerSheetLabel('ar', 2)).last);
    await tester.pumpAndSettle();

    // The draft is what the submit map is built from, so this is the number the job carries.
    expect(setupBridge!.printDraft['pagesPerSheet'], 2);
    await finish(tester);
  });

  testWidgets('Row6_19APrinterThatAdvertisedNothingGetsARowThatSaysSo', (tester) async {
    await pumpSetup(tester);
    // Still no control: nothing offers a value this printer never advertised.
    expect(fieldFinder('pagesPerSheet'), findsNothing);
    // But the row stays, with the same read-only line the finishing field draws. A setting that
    // vanishes is indistinguishable from a setting that does not exist, and the person cannot tell
    // whether their printer cannot do it or the app never asked.
    expect(find.text('صفحات لكل ورقة'), findsWidgets);
    expect(find.byKey(const ValueKey('setup-option-pagesPerSheet-readonly')), findsOneWidget);
    expect(find.text('لم تُبلّغ الطابعة'), findsWidgets);
    await finish(tester);
  });

  testWidgets('Row6_19AStoredCountThePrinterNoLongerOffersIsDropped', (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [printerMap()],
          'jobs': const [],
          'settings': const {},
          'preview': previewPayload(),
        };
      }
      if (call.method == 'getPreviewState') return previewPayload();
      if (call.method == 'getPrintSetupState') {
        return setupPayload(pagesPerSheetModes: const [1, 2]);
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    setupBridge = bridge;
    bridge.selectPrinter('p1');
    // A draft from an earlier setup that carried 4. This printer lists 1 and 2.
    bridge.updatePrintDraftValue('pagesPerSheet', 4);
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: Builder(
          builder: (context) => PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      ),
    ));
    await tester.pumpAndSettle();

    // The screen drops it instead of showing a selection the payload does not contain, and the
    // draft is cleared so the job cannot carry a sheet count this printer never offered.
    expect(setupBridge!.printDraft['pagesPerSheet'], isNull);
    expect(offered(tester), ['DEFAULT', '1', '2']);
    await finish(tester);
  });
}
