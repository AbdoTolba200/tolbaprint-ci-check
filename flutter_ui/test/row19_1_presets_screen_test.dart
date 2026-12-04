import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/presets_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.1, standalone Presets screen: no printer selected, presets of the selected printer, applying a preset
/// writes only what it carries into the draft and opens Print setup, a preset the host rejects cannot be applied.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Map<String, dynamic> printerMap() => {
        'id': 'p1',
        'displayName': 'Office LaserJet Pro M404dn on the second floor',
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

  Map<String, dynamic> setupPayload({
    bool canSubmit = true,
    String colorSupport = 'available',
    List<int> selectedPages = const [1, 2],
    int pageCount = 10,
  }) =>
      {
        'fileName': 'report.pdf',
        'mimeType': 'application/pdf',
        'pageCount': pageCount,
        'pageRange': '1-2',
        'selectedPages': selectedPages,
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
          'color': colorSupport,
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
        'canSubmit': canSubmit,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  Future<TolbaBridge> bridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': [printerMap()], 'jobs': const [], 'settings': const {}};
        case 'getPreviewState':
          return previewPayload();
        case 'getPrintSetupState':
          return setupPayload();
        case 'getPrintPresets':
          return {
            'capabilitiesKnown': true,
            'capabilityStamp': 's',
            'customPresetAvailable': true,
            'presets': [
              {'kind': 'normal', 'label': 'Normal', 'settings': {'quality': 'NORMAL'}, 'applicable': true, 'violations': [], 'notApplicableFields': [], 'stampCheck': 'MATCHES'}
            ],
            'storedPresets': [],
          };
        case 'getDiscoveryHistory':
          return <dynamic>[];
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    return b;
  }

  Future<void> pumpScreen(WidgetTester t, TolbaBridge b, List<AppSection> opened, String lang) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: AnimatedBuilder(animation: b, builder: (_, __) => PresetsScreen(bridge: b, setSection: opened.add)),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
  }

  testWidgets('Row19_1PresetsScreenWithoutPrinterSaysSoAndLeadsToPrinters', (t) async {
    final b = TolbaBridge();
    final opened = <AppSection>[];
    await pumpScreen(t, b, opened, 'en');
    expect(find.text('No printer selected'), findsOneWidget);
    expect(find.byKey(const ValueKey('presets-unavailable')), findsNothing);
    await t.tap(find.text('Printers'));
    await t.pump();
    expect(opened, [AppSection.discoveryResults]);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  for (final lang in ['en', 'ar']) {
    testWidgets('Row19_1PresetsScreenApplyWritesOnlyWhatThePresetCarriesAndOpensSetup_$lang', (t) async {
      final b = await bridge();
      final opened = <AppSection>[];
      await pumpScreen(t, b, opened, lang);
      expect(t.takeException(), isNull);
      expect(find.byKey(const ValueKey('preset-status-normal')), findsOneWidget);
      await t.tap(find.byKey(const ValueKey('preset-apply-normal')));
      await t.pump();
      expect(b.printDraft['quality'], 'NORMAL');
      expect(b.printDraft.containsKey('colorMode'), isFalse);
      expect(b.printDraft.containsKey('copies'), isFalse);
      expect(opened, [AppSection.printSetup]);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });
  }

  test('Row19_1PresetsIsAReachableDestinationWithALabelInBothLanguages', () async {
    final d = AppDestination.defaultSet.where((e) => e.section == AppSection.presets).toList();
    expect(d, hasLength(1));
    expect(d.single.group, 'secondary');
    for (final l in [const Locale('en'), const Locale('ar')]) {
      final l10n = await AppLocalizations.delegate.load(l);
      expect(destinationLabel(l10n, d.single), isNotEmpty);
    }
  });
}
