import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/app_shell.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.3 Responsive Layout: the app shell with its main tabs at tablet, desktop-width and landscape-phone sizes,
/// ar and en. Each page is scrolled to the end and any layout exception fails the test.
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

  Future<void> run(WidgetTester t, Size size, String lang, AppSection section) async {
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridge();
    Widget page(BuildContext context, AppSection s) {
      switch (s) {
        case AppSection.dashboard:
          return DashboardScreen(bridge: b, setSection: (_) {});
        case AppSection.discoveryResults:
          return DiscoveryResultsScreen(bridge: b, setSection: (_) {});
        case AppSection.jobHistory:
          return JobHistoryScreen(bridge: b, setSection: (_) {});
        default:
          return SettingsScreen(bridge: b, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {});
      }
    }

    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: AnimatedBuilder(
        animation: b,
        builder: (_, __) => TolbaAppShell(
          bridge: b,
          destinations: AppDestination.defaultSet,
          activeSection: section,
          pageBuilder: page,
          setSection: (_) {},
        ),
      ),
    ));
    await t.pump(const Duration(milliseconds: 400));
    await t.pump(const Duration(milliseconds: 400));
    final errors = <Object>[];
    void grab() {
      final e = t.takeException();
      if (e != null) errors.add(e);
    }

    grab();
    final scrollable = find.byType(Scrollable);
    if (scrollable.evaluate().isNotEmpty) {
      for (var k = 0; k < 30 && errors.isEmpty; k++) {
        await t.drag(scrollable.first, const Offset(0, -250), warnIfMissed: false);
        await t.pump(const Duration(milliseconds: 100));
        grab();
      }
    }
    await t.pumpWidget(const SizedBox());
    b.dispose();
    expect(errors, isEmpty);
  }

  const sizes = <String, Size>{
    'tablet_portrait_800x1280': Size(800, 1280),
    'tablet_landscape_1280x800': Size(1280, 800),
    'phone_landscape_700x320': Size(700, 320),
    'phone_landscape_568x320': Size(568, 320),
  };
  for (final lang in ['en', 'ar']) {
    for (final e in sizes.entries) {
      for (final section in [AppSection.dashboard, AppSection.discoveryResults, AppSection.jobHistory, AppSection.settings]) {
        testWidgets('Layout19_3ShellHasNoLayoutException_${section.name}_${e.key}_$lang', (t) => run(t, e.value, lang, section));
      }
    }
  }
}
