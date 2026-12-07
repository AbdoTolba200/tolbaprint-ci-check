// Spec 50.4, 50.5, 50.38-50.41, 50.43, 50.44 - the suggestion line as the user meets it.
//
// The widget test (row4_suggestion_test.dart) proves the line. This file proves the mount: that
// print_setup_screen.dart constructs SuggestionLine with the real setup, the real printer and a
// writer that reaches the bridge draft. A source-text check would not do that, so nothing here
// reads a file: the screen is pumped and the draft is inspected.
//
// The assertion that matters: the suggestion the host gives is in bridge.printDraft afterwards.
// A screen that constructed the line with a no-op onApply would render the same pixels and fail
// this test.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/suggestion_line.dart';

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

  Map<String, dynamic> setupPayload() {
    List<Map<String, String>> opts(List<String> ids) =>
        [for (final i in ids) {'id': i, 'label': i}];
    return {
      'fileName': 'report.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 10,
      'pageRange': '1-2',
      'selectedPages': [1, 2],
      'supportsPageSelection': true,
      'protocolOptions': opts(['AUTO', 'IPP']),
      'paperSizes': opts(['A4', 'A5']),
      'colorModes': opts(['AUTO', 'COLOR']),
      'duplexModes': opts(['SIMPLEX', 'DUPLEX']),
      'qualities': opts(['NORMAL', 'HIGH']),
      'inputTrays': opts(['AUTO', 'tray-1']),
      'orientations': opts(['PORTRAIT']),
      'mediaTypes': opts(['Auto']),
      'scalingModes': const <String>[],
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
      'catalogImageUrl': '',
      'catalogImageAssetKey': '',
      'capabilityTruth': 'reported',
      'capabilitySource': 'IPP',
    };
  }

  /// Pumps the real setup screen with one printer selected and one suggestion waiting.
  Future<TolbaBridge> pumpScreen(WidgetTester t,
      {Map<String, dynamic>? suggestion}) async {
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
        case 'suggestSettings':
          return suggestion;
      }
      return null;
    });

    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    t.view.physicalSize = const Size(900, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSetupScreen(bridge: bridge, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    return bridge;
  }

  testWidgets('the setup screen constructs the suggestion line with the real setup and printer',
      (t) async {
    final bridge = await pumpScreen(t, suggestion: {
      'ok': true,
      'reason': 'history',
      'docKind': 'document',
      'values': {'paperSize': 'A5', 'duplexMode': 'DUPLEX'},
    });

    final line = find.byType(SuggestionLine);
    expect(line, findsOneWidget,
        reason: 'the screen has to mount the line, not just define it');

    final widget = t.widget<SuggestionLine>(line);
    expect(widget.printerId, 'p1',
        reason: 'the line asks about the printer the user selected');
    expect(widget.setup.paperSizes.map((o) => o.id), contains('A5'),
        reason: 'the line is handed the host payload, not an empty setup');
    expect(widget.setup.defaults['paperSize'], 'A4');
    bridge.dispose();
  });

  testWidgets('what the suggestion says reaches the draft the submit is built from',
      (t) async {
    final bridge = await pumpScreen(t, suggestion: {
      'ok': true,
      'reason': 'history',
      'values': {'paperSize': 'A5', 'duplexMode': 'DUPLEX'},
    });

    expect(bridge.printDraft['paperSize'], 'A5',
        reason: 'the screen wrote the suggested paper size into the draft');
    expect(bridge.printDraft['duplexMode'], 'DUPLEX',
        reason: 'and the suggested duplex mode with it');
    expect(find.byKey(const Key('suggestion-line')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('the undo on the mounted line puts the draft back where it was',
      (t) async {
    final bridge = await pumpScreen(t, suggestion: {
      'ok': true,
      'reason': 'history',
      'values': {'paperSize': 'A5'},
    });

    expect(bridge.printDraft['paperSize'], 'A5');
    final undo = find.byKey(const Key('suggestion-undo'));
    expect(undo, findsOneWidget);
    await t.ensureVisible(undo);
    await t.tap(undo);
    await t.pumpAndSettle();

    expect(bridge.printDraft['paperSize'], 'A4',
        reason: 'the screen undo restores the printer default it started from');
    bridge.dispose();
  });

  testWidgets('a host with nothing to suggest leaves the draft on the printer defaults',
      (t) async {
    final bridge = await pumpScreen(t, suggestion: {'ok': false, 'values': const {}});

    expect(bridge.printDraft['paperSize'], 'A4');
    expect(bridge.printDraft['duplexMode'], 'SIMPLEX');
    expect(find.byKey(const Key('suggestion-line')), findsNothing,
        reason: 'no line when the host has no history for this printer');
    bridge.dispose();
  });
}
