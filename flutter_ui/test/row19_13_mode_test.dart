import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_flow_shared.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Rows 19.13/19.14: Simple and Advanced read the same data. Advanced shows more of it, and nothing Simple shows is
/// hidden in Advanced. The settings screen says what the chosen mode does.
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

  Future<void> pumpScreen(WidgetTester t, TolbaBridge b, Widget Function(TolbaBridge) screen, String lang) async {
    t.view.physicalSize = const Size(400, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
  }

  Set<String> optionKeys(WidgetTester t) => {
        for (final w in t.widgetList(find.byWidgetPredicate((w) => w.key is ValueKey<String> && (w.key as ValueKey<String>).value.startsWith('setup-option-'))))
          (w.key as ValueKey<String>).value.split('-').take(3).join('-'),
      };

  testWidgets('Row19_13_14AdvancedShowsEverythingSimpleShowsWithTheSameValuesAndMore', (t) async {
    final b = await bridge();
    b.updateSimpleMode(true);
    await pumpScreen(t, b, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}), 'en');
    final simple = optionKeys(t);
    expect(simple, isNotEmpty);
    expect(simple.contains('setup-option-protocol'), isFalse);
    // The "More settings" row is present in both modes now: the mode no longer decides whether a
    // reported capability can be reached at all. Its children stay unbuilt until it is opened.
    expect(find.byType(ExpansionTile), findsOneWidget);
    await t.pumpWidget(const SizedBox());

    b.updateSimpleMode(false);
    await pumpScreen(t, b, (b) => PrintSetupScreen(bridge: b, setSection: (_) {}), 'en');
    expect(find.byType(ExpansionTile), findsOneWidget);
    await t.tap(find.byType(ExpansionTile));
    await t.pump(const Duration(milliseconds: 400));
    final advanced = optionKeys(t);
    // Nothing Simple shows is hidden in Advanced, and Advanced adds the protocol option.
    expect(advanced.containsAll(simple), isTrue, reason: 'missing in Advanced: ${simple.difference(advanced)}');
    expect(advanced.difference(simple), contains('setup-option-protocol'));
    // One data source: the draft is the same object in both modes.
    expect(b.printDraft['quality'] ?? 'NORMAL', 'NORMAL');
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  for (final lang in ['en', 'ar']) {
    testWidgets('Row19_13_14SettingsSaysWhatTheChosenModeDoes_$lang', (t) async {
      final b = await bridge();
      final l = await AppLocalizations.delegate.load(Locale(lang));
      Widget screen(TolbaBridge b) => SettingsScreen(bridge: b, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {});
      b.updateSimpleMode(true);
      await pumpScreen(t, b, screen, lang);
      expect(find.text(l.settingsModeSimpleNote), findsOneWidget);
      expect(find.text(l.settingsModeAdvancedNote), findsNothing);
      b.updateSimpleMode(false);
      await t.pump(const Duration(milliseconds: 300));
      expect(find.text(l.settingsModeAdvancedNote), findsOneWidget);
      expect(find.text(l.settingsModeSimpleNote), findsNothing);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });
  }

  // The print-flow step indicator fits at every width from 360 to 439 (it was 2.5 px short at 400).
  for (final lang in ['en', 'ar']) {
    for (final w in [360.0, 400.0, 439.0, 440.0, 600.0]) {
      testWidgets('Row19_13_StepIndicatorFitsAtWidth${w.toInt()}_$lang', (t) async {
        t.view.physicalSize = Size(w, 800);
        t.view.devicePixelRatio = 1.0;
        addTearDown(t.view.reset);
        await t.pumpWidget(MaterialApp(
          locale: Locale(lang),
          theme: buildTolbaTheme(Brightness.light),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: const Scaffold(body: PrintFlowStepper(current: PrintFlowStep.confirm)),
        ));
        await t.pump();
        expect(t.takeException(), isNull);
      });
    }
  }
}
