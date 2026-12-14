import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 50.17, the half the card cannot carry: where the plain capability
/// summary sits on the print settings screen, and the one tap that opens the
/// full capabilities page from it.
///
/// The card's own behaviour (the sentence, the last-verified line, the trace)
/// is asserted in capability_summary_test.dart. This file pumps the real
/// PrintSetupScreen, so it fails if the card is moved off the top of the setup
/// or the details button stops reaching the capabilities screen.
///
/// Bridge mocking follows the idiom in print_flow_test.dart: a mock
/// MethodChannel handler plus a real TolbaBridge bootstrapped from fixture
/// payloads. The bridge owns a polling timer, so it is disposed inside the
/// test body.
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

  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-2',
        'selectedPages': [1, 2],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'IPP', 'label': 'IPP'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'COLOR', 'label': 'Color'},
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

  /// What the host really sends for one printer: every attribute with its own
  /// source and the time it was verified.
  Map<String, dynamic> capabilitiesPayload() => {
        'attributes': [
          {
            'key': 'supportedColorModes',
            'label': 'Color modes',
            'value': 'Mono',
            'state': 'supported',
            'source': 'IPP',
            'lastVerifiedAt': DateTime.now()
                .subtract(const Duration(days: 1))
                .millisecondsSinceEpoch,
            'confidence': 'CONFIRMED',
          },
        ],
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
        case 'getPrinterCapabilities':
          return capabilitiesPayload();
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

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  testWidgets(
      'row 17: the summary sits at the top of the setup, above the suggestion',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // S4 turned the card into a collapsed row: the card is not mounted until
    // the row is opened, so the row is what sits above the suggestion now.
    final row = find.byKey(const ValueKey('setup-capability-row'));
    expect(row, findsOneWidget,
        reason: 'the summary row is mounted for the selected printer');
    expect(find.byKey(const ValueKey('capsum-p1')), findsNothing,
        reason: 'the card is behind the row, not above the settings');
    final suggestion = find.byKey(const ValueKey('suggestion-p1'));
    expect(suggestion, findsOneWidget);
    expect(
      tester.getTopLeft(row).dy,
      lessThan(tester.getTopLeft(suggestion).dy),
      reason: 'the summary row stays at the top of the setup, above the '
          'suggestion line, so the plain answer is read before anything else',
    );
    await tester.tap(row);
    await tester.pumpAndSettle();
    final card = find.byKey(const ValueKey('capsum-p1'));
    expect(card, findsOneWidget,
        reason: 'opening the row mounts the same summary card as before');
    expect(
      tester.getTopLeft(card).dy,
      lessThan(tester.getTopLeft(suggestion).dy),
      reason: 'opened in place, still above the suggestion line',
    );

    bridge.dispose();
  });

  testWidgets(
      'the capability row is a button that carries its own expanded state',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // The row is hand-built, so nothing announces it for free: the state, the
    // button flag and the label have to be there and change in the same tap.
    final row = find.byKey(const ValueKey('setup-capability-row'));
    final title = tester
        .widget<Text>(find.descendant(of: row, matching: find.byType(Text)))
        .data!;
    expect(title, isNotEmpty);
    // ignore: avoid_print
    final f = tester.getSemantics(row).getSemanticsData().flagsCollection;
    // ignore: avoid_print
    expect(
      tester.getSemantics(row),
      containsSemantics(
        isButton: true,
        hasExpandedState: true,
        isExpanded: false,
        label: title,
      ),
      reason: 'collapsed: a button, labelled with the row, announcing it can expand',
    );
    expect(find.byKey(const ValueKey('capsum-p1')), findsNothing);

    await tester.tap(row);
    await tester.pumpAndSettle();

    expect(
      tester.getSemantics(row),
      containsSemantics(
        isButton: true,
        hasExpandedState: true,
        isExpanded: true,
        label: title,
      ),
      reason: 'the state flips in the same interaction that shows the card',
    );
    expect(find.byKey(const ValueKey('capsum-p1')), findsOneWidget);

    bridge.dispose();
  });

  testWidgets('row 17: one tap on the summary opens the full capabilities page',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(find.byType(CapabilitiesScreen), findsNothing);
    await tester.tap(find.byKey(const ValueKey('setup-capability-row')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('capsum-details')));
    await tester.pumpAndSettle();
    expect(find.byType(CapabilitiesScreen), findsOneWidget,
        reason: 'the details button opens the full matrix, not a placeholder');

    bridge.dispose();
  });

  testWidgets(
      'the copies counter follows the saved numeral style, like the rest of the app',
      (tester) async {
    useTallViewport(tester);
    // The host can send Hindi digits as the saved choice; every count in the app follows it.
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
          return setupPayload()..['pagesPerSheetModes'] = [1, 2, 4];
        case 'getPrinterCapabilities':
          return capabilitiesPayload();
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    bridge.numerals.value = NumeralStyle.hindi;

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // One copy, in Hindi digits: the counter is a count like any other.
    expect(
      tester.widget<Text>(find.byKey(const Key('setup-copies-value'))).data,
      '\u0661',
    );

    // A change while the screen is open redraws it: the choice is not baked in at first build.
    bridge.numerals.value = NumeralStyle.western;
    await tester.pumpAndSettle();
    expect(
      tester.widget<Text>(find.byKey(const Key('setup-copies-value'))).data,
      '1',
    );

    bridge.dispose();
  });
}
