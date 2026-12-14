import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/waste_check_section.dart';

/// Row 50.22: one dismissible alert - "47 pages, 31 of them nearly blank" - with an option to leave them
/// out of the print plan.
///
/// The page's own note on the row: "dismissible" was witnessed and "one" was not, because nothing counted
/// the alerts - a second one on the same screen would not red anything. So this counts: the number of
/// waste-check alerts mounted on the real confirm screen, and the number of times the alert's title is
/// drawn. The failure message names how many were found and where they sit, because the next person to add
/// an alert will be reading it.
///
/// What must turn these red:
///  - a second mount of WasteCheckSection on the confirm screen: the count is 2 and the message lists both
///    positions;
///  - a title drawn twice by the section itself: the text count is 2;
///  - dismissal that hides one alert and leaves another: after the tap the count is not zero.
///
/// What this does not do: it does not count alerts of other kinds (a fault line, a capability warning) -
/// the row is about this one - and it does not tap the exclude button through to the engine, which is
/// row 20's own witness.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final blankPages = [for (var i = 2; i <= 32; i++) i]; // 31 pages of 47

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
        'id': 'p1',
        'displayName': 'Office HP',
        'vendor': 'HP',
        'model': 'M404',
        'family': 'laser',
        'imageUrl': '',
        'imageAssetKey': 'generic',
        'onlineState': 'online',
        'readinessState': 'ready',
        'confidenceLabel': '',
        'confidenceScore': 1.0,
        'connectionKind': 'lan',
        'primaryProtocol': 'IPP',
        'ipAddress': '10.0.0.5',
        'lastSeenText': '',
        'hasConsumables': false,
        'hasTrayData': false,
        'hasLiveStatus': false,
        'catalogMatchType': 'generic_fallback',
        'catalogMatchConfidence': 0.0,
        'catalogDisplayLabel': 'Printer',
        'visualRepresentative': false,
      };

  Map<String, dynamic> setupPayload() => <String, dynamic>{
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 47,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': <dynamic>[
          <String, dynamic>{'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'duplexModes': <dynamic>[
          <String, dynamic>{'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': <dynamic>[
          <String, dynamic>{'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': <dynamic>[
          <String, dynamic>{'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': <dynamic>[
          <String, dynamic>{'id': 'Auto', 'label': 'Auto'},
        ],
        'support': <String, dynamic>{
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': <String, dynamic>{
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
        'catalog': <String, dynamic>{'matchType': 'exact_model', 'displayLabel': 'HP'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  /// Where each alert a person can actually see sits, so a failure names positions and not only a number.
  ///
  /// A dismissed section stays in the tree and renders nothing, so counting widgets alone would call a
  /// dismissed alert present. What counts here is what has size on screen.
  List<String> alertSpots(WidgetTester tester) {
    final spots = <String>[];
    for (final element in find.byType(WasteCheckSection).evaluate()) {
      final box = element.renderObject as RenderBox?;
      if (box == null) continue;
      if (box.size.width <= 0 || box.size.height <= 0) continue;
      spots.add('${element.widget.key ?? '(no key)'} at ${box.localToGlobal(Offset.zero)}');
    }
    return spots;
  }

  Future<void> pumpScreen(WidgetTester tester) async {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'report.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 4096,
            'pageSelectionSupported': true,
            'totalPages': 47,
            'selectedPages': const <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return setupPayload();
        case 'detectBlankPages':
          return <String, dynamic>{
            'ok': true,
            'reason': 'OK',
            'scanned': 47,
            'blankPages': blankPages,
            'complete': true,
            'sourceId': 'report.pdf',
          };
        case 'setPreviewPageRange':
          return <String, dynamic>{'ok': true};
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
  }

  testWidgets('row 50.22: the confirm screen shows one dismissible blank-pages alert', (tester) async {
    await pumpScreen(tester);

    final spots = alertSpots(tester);
    expect(spots.length, 1,
        reason: 'the row says ONE alert; found ${spots.length} on the confirm screen: $spots');

    final title = find.textContaining('صفحة تبدو فاضية');
    final drawn = title.evaluate().length;
    expect(drawn, 1,
        reason: 'the alert title must be drawn once; found $drawn at ${alertSpots(tester)}');
    expect(find.text('31 من 47 صفحة تبدو فاضية'), findsOneWidget);

    // The option the row requires beside the alert.
    expect(find.byKey(const ValueKey('waste-exclude')), findsOneWidget,
        reason: 'the alert must offer to leave the blank pages out');

    await tester.tap(find.byKey(const ValueKey('waste-keep')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    final after = alertSpots(tester);
    expect(after, isEmpty,
        reason: 'dismissing the one alert must leave none; still mounted: $after');
    expect(find.textContaining('صفحة تبدو فاضية'), findsNothing,
        reason: 'and its title must be gone with it');
  });
}
