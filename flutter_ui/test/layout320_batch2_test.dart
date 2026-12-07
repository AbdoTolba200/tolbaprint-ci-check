import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Layout sweep, batch 2: printer details, settings, print setup (with the presets panel) at 320x640, ar and en,
/// at normal and 2x text scale. Each screen is scrolled to the end, so lazily built items are laid out too, and any
/// layout exception (tester.takeException) after any step fails the test.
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

  Future<void> run(WidgetTester t, String lang, double scale, Widget Function(TolbaBridge) screen) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridge();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (context, child) => MediaQuery(data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)), child: child!),
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    final errors = <Object>[];
    void grab() {
      final e = t.takeException();
      if (e != null) errors.add(e);
    }
    grab();
    // Scroll to the end in steps, checking after each one.
    final scrollable = find.byType(Scrollable);
    if (scrollable.evaluate().isNotEmpty) {
      for (var k = 0; k < 40 && errors.isEmpty; k++) {
        await t.drag(scrollable.first, const Offset(0, -250));
        await t.pump(const Duration(milliseconds: 100));
        grab();
      }
    }
    // StaggeredEntrance starts a 300 ms timer for every section it mounts (motion.dart:70), so the
    // last scroll step leaves one pending and the framework reports it as an unfinished test rather
    // than giving the layout check a verdict. Advance past the stagger, then unmount.
    await t.pump(const Duration(milliseconds: 400));
    grab();
    await t.pumpWidget(const SizedBox());
    b.dispose();
    expect(errors, isEmpty);
  }

  for (final lang in ['en', 'ar']) {
    for (final scale in [1.0, 2.0]) {
      testWidgets('Layout320PrinterDetailsHasNoLayoutException_${lang}_x$scale', (t) async {
        await run(t, lang, scale, (b) => PrinterDetailsScreen(bridge: b, setSection: (_) {}));
      });
      testWidgets('Layout320SettingsHasNoLayoutException_${lang}_x$scale', (t) async {
        await run(t, lang, scale, (b) => SettingsScreen(bridge: b, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {}));
      });
      testWidgets('Layout320PrintSetupWithPresetsHasNoLayoutException_${lang}_x$scale', (t) async {
        await run(t, lang, scale, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}));
      });
    }
  }
}
