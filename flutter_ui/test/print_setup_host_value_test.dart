import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 7.6: the option on screen is the value the job sends.
///
/// The host can hand the setup a value this printer's payload does not list - a
/// draft restored from a backup, a preset saved against another printer, a value
/// the printer reported before it was updated. The screen used to clamp that
/// value to the first option in the list while the draft kept carrying the
/// host's value, so the person read one thing and sent another.
///
/// These two tests pin both halves of the row: an unlisted value is on screen as
/// itself, and the draft still carries it afterwards. They fail on the old code
/// with "Normal" (or no value at all) on screen next to a draft saying "DRAFT"
/// (or "A3").
///
/// Bridge mocking follows print_setup_screen_test.dart: a mock MethodChannel
/// handler plus a real TolbaBridge bootstrapped from fixture payloads. The
/// bridge owns a polling timer, so it is disposed inside the test body.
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

  /// The printer reports one quality and one paper size. The host's draft names
  /// a quality and a paper size this payload does not list: "DRAFT" and "A3".
  /// Both are values the job would carry on the wire.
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
          'paperSize': 'A3',
          'paperSource': 'AUTO',
          'quality': 'DRAFT',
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
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  testWidgets('row 7.6: a quality the payload does not list is shown as itself',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(bridge.printDraft['quality'], 'DRAFT',
        reason: 'the draft is the value the job carries, and it is untouched');
    expect(find.text('DRAFT'), findsOneWidget,
        reason: '7.6: the field shows the value that will be sent');
    expect(find.text('Normal'), findsNothing,
        reason: '7.6: the first reported option is never a stand-in for a '
            'value the host chose');

    bridge.dispose();
  });

  testWidgets('row 7.6: a paper size the payload does not list is shown, not blanked',
      (tester) async {
    useTallViewport(tester);
    final bridge = await bootstrappedBridge();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    expect(bridge.printDraft['paperSize'], 'A3');
    expect(find.text('A3'), findsOneWidget,
        reason: '7.6: a paper size the printer does not list is still the one '
            'the job sends, so the field must name it rather than sit empty');

    bridge.dispose();
  });
}
