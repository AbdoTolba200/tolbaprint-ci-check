import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// The confirm screen's title agrees with the step strip above it.
///
/// The strip counts the journey from the enum that drives it (source, preview, setup, confirm, live), so on this screen
/// it says "Step 4 of 5". The title said "Step 5: confirm printing" - the fifth step is the live job, not this one. A
/// person reading the two together is told they are further along than they are.
///
/// What this covers: the strip and the title as the real screen draws them, in Arabic and in English, and that the
/// numbers they state agree.
/// What it does not cover: the other steps' titles, which do not carry a number at all.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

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
        'fileName': 'scan.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 2,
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

  Future<TolbaBridge> pumpConfirm(WidgetTester tester, String locale) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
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
            'fileName': 'scan.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': const <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return setupPayload();
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        default:
          return null;
      }
    });
    tester.view.physicalSize = const Size(900, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    return bridge;
  }

  int? firstNumber(String s) {
    final m = RegExp(r'\d+').firstMatch(s);
    return m == null ? null : int.parse(m.group(0)!);
  }

  testWidgets('the strip and the title state the same step number, in Arabic and in English', (tester) async {
    for (final locale in ['ar', 'en']) {
      final bridge = await pumpConfirm(tester, locale);
      final l10n = await AppLocalizations.delegate.load(Locale(locale));

      final titleFinder = find.text(l10n.confirmTitle);
      expect(titleFinder, findsOneWidget, reason: 'the confirm title must be on screen ($locale)');
      final title = tester.widget<Text>(titleFinder).data!;

      // The strip's own count, read from the screen rather than assumed: "الخطوة 4 من 5" / "Step 4 of 5".
      final stripFinder = find.byWidgetPredicate((w) =>
          w is Text && (w.data ?? '').contains(locale == 'ar' ? ' من 5' : ' of 5'));
      expect(stripFinder, findsWidgets, reason: 'the step strip must state its own count ($locale)');
      final strip = tester.widget<Text>(stripFinder.first).data!;

      expect(firstNumber(title), firstNumber(strip),
          reason: 'the title says step ${firstNumber(title)} and the strip says step ${firstNumber(strip)} ($locale): '
              '"$title" against "$strip"');

      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  });
}
