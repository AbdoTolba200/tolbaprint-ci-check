import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';

/// Row 0.5: "do not offer an option the printer does not support."
///
/// The witness is recorded capability data and the real setup screen: this printer reports exactly
/// one value in every list, and the screen must offer exactly that. A value it never mentioned is
/// not a choice, and a control that lists one is the app inventing a capability.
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

  /// Every list holds exactly what this printer reported. DUPLEX, COLOR, HIGH, A3 and punch are
  /// values it never mentioned; none of them may reach the screen.
  Map<String, dynamic> setupPayload() => {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 10,
        'pageRange': '1-2',
        'selectedPages': [1, 2],
        'supportsPageSelection': true,
        'protocolOptions': [
          {'id': 'IPP', 'label': 'IPP'},
        ],
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': [
          {'id': 'MONO', 'label': 'Mono'},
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
        'finishings': [
          {'id': 'staple', 'label': '\u062a\u062f\u0628\u064a\u0633'},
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
          'protocol': 'IPP',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'AUTO',
          'quality': 'NORMAL',
          'colorMode': 'MONO',
          'duplexMode': 'SIMPLEX',
          'scalingMode': 'Fit',
            },
        'warnings': const <String>[],
        'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: PrintSetupScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  testWidgets('row 0.5: every control offers only the value this printer reported',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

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
          return {'attributes': const []};
        default:
          return null;
      }
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();

    // What each control actually offers, read off the widget rather than tapped for: the menu is
    // the list, and this asserts the list.
    // The empty string is the host's "no choice" entry (take a finishing back, let the printer
    // decide), not an option the printer failed to report, so it is allowed where it exists.
    const reported = <String, Set<String>>{
      'orientation': {'PORTRAIT'},
      'paperSize': {'A4'},
      'colorMode': {'MONO'},
      'duplexMode': {'SIMPLEX'},
      'quality': {'NORMAL'},
      'finishing': {'', 'staple'},
    };

    reported.forEach((optionKey, offeredExpected) {
      final control = find.byWidgetPredicate(
        (w) =>
            w.key is ValueKey<String> &&
            (w.key as ValueKey<String>).value.startsWith('setup-option-$optionKey-'),
        description: 'the $optionKey control',
      );
      expect(control, findsOneWidget,
          reason: '0.5: the $optionKey control is on the print path, so its list can be read');
      final inner = find.descendant(
        of: control,
        matching: find.byType(DropdownButton<String>),
      );
      expect(inner, findsOneWidget, reason: 'the $optionKey control draws one dropdown');
      final dropdown = tester.widget<DropdownButton<String>>(inner);
      final offered = dropdown.items!.map((item) => item.value).toSet();
      expect(offered, offeredExpected,
          reason: '0.5: $optionKey offered $offered, and the printer reported only '
              '$offeredExpected (plus the no-choice entry where one exists)');
    });

    // The other half of the same rule: nothing unreported is on the screen at all, in any control.
    for (final absent in ['DUPLEX', 'COLOR', 'HIGH', 'A3', 'punch']) {
      expect(find.text(absent), findsNothing,
          reason: '0.5: this printer never reported $absent, so it is not an option here');
    }

    bridge.dispose();
  });
}
