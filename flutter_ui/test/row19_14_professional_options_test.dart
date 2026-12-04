import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.14, professional print options: shown in Advanced only, only what the printer reported, read-only,
/// and "not reported" (never "unsupported") when the host reports none or cannot answer.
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

  Object? proAnswer;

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
        case 'getProfessionalPrintOptions':
          expect((c.arguments as Map)['printerId'], 'p1');
          return proAnswer;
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

  Future<void> openAdvanced(WidgetTester t, TolbaBridge b, {required bool simple, String lang = 'en'}) async {
    t.view.physicalSize = const Size(900, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    b.updateSimpleMode(simple);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => PrintSetupScreen(bridge: b, setSection: (_) {}))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    if (!simple) {
      await t.tap(find.byType(ExpansionTile));
      await t.pump(const Duration(milliseconds: 400));
      await t.pump(const Duration(milliseconds: 400));
    }
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('Row19_14ProfessionalOptionsShowOnlyReportedOnesInAdvanced_$lang', (t) async {
      proAnswer = {
        'ok': true,
        'options': [
          {'key': 'paperSource', 'label': 'Paper source', 'values': ['tray-1', 'manual'], 'reported': true},
          {'key': 'resolution', 'label': 'Resolution', 'values': ['600dpi'], 'reported': true},
          {'key': 'finishings', 'label': 'Finishings label from host', 'values': [], 'reported': true},
          {'key': 'outputBin', 'label': 'Output bin', 'values': ['top'], 'reported': false},
        ],
      };
      final b = await bridge();
      final l = await AppLocalizations.delegate.load(Locale(lang));
      await openAdvanced(t, b, simple: false, lang: lang);
      expect(find.text(l.proOptionsTitle), findsOneWidget);
      expect(find.byKey(const ValueKey('pro-option-paperSource')), findsOneWidget);
      expect(find.text('tray-1'), findsOneWidget);
      expect(find.text('manual'), findsOneWidget);
      expect(find.text('600dpi'), findsOneWidget);
      // Known keys are localized by key; an unknown key keeps the host's label.
      expect(find.descendant(of: find.byKey(const ValueKey('pro-option-paperSource')), matching: find.text(l.setupPaperSource)), findsOneWidget);
      expect(find.descendant(of: find.byKey(const ValueKey('pro-option-resolution')), matching: find.text(l.proOptionResolution)), findsOneWidget);
      expect(find.text('Finishings label from host'), findsOneWidget);
      // An option the printer did not report is not shown at all, and not as "unsupported".
      expect(find.byKey(const ValueKey('pro-option-outputBin')), findsNothing);
      expect(find.text('top'), findsNothing);
      // Reported with no values: says so.
      expect(find.text(l.proOptionsValuesNotReported), findsOneWidget);
      expect(find.text(l.proOptionsReadOnly), findsOneWidget);
      expect(t.takeException(), isNull);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    });
  }

  testWidgets('Row19_14ProfessionalOptionsAreNotShownInSimpleMode', (t) async {
    proAnswer = {'options': [{'key': 'finishings', 'label': 'Finishings', 'values': ['staple'], 'reported': true}]};
    final b = await bridge();
    await openAdvanced(t, b, simple: true);
    expect(find.text('Professional options'), findsNothing);
    expect(find.text('staple'), findsNothing);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('Row19_14NoReportedOptionsOrNoAnswerSaysNotReportedNeverUnsupported', (t) async {
    for (final answer in <Object?>[null, {'ok': true, 'options': <Object>[]}, {'ok': false, 'options': [{'key': 'x', 'label': 'X', 'values': ['a'], 'reported': true}]}, {'options': [{'key': 'x', 'label': 'X', 'values': ['a'], 'reported': false}]}]) {
      proAnswer = answer;
      final b = await bridge();
      await openAdvanced(t, b, simple: false);
      expect(find.byKey(const ValueKey('pro-options-none')), findsOneWidget);
      expect(find.text('This printer did not report any professional options.'), findsOneWidget);
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
  });
}
