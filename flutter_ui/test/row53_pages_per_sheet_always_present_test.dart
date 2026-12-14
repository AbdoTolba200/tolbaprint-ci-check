import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// The audit's S3: pages per sheet used to vanish from the screen when the printer reported no
/// number-up modes, while every other unreported option kept its row and said so. A setting that
/// disappears is indistinguishable from a setting that does not exist, and the person cannot tell
/// whether their printer cannot do it or the app forgot to ask.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> payload({List<int>? modes}) => {
        'fileName': 'doc.pdf', 'mimeType': 'application/pdf', 'pageCount': 10,
        'pageRange': '1-10', 'selectedPages': const <int>[], 'supportsPageSelection': true,
        'protocolOptions': [{'id': 'IPP', 'label': 'IPP'}],
        'paperSizes': [{'id': 'A4', 'label': 'A4'}],
        'colorModes': [{'id': 'MONO', 'label': 'Black and white'}],
        'duplexModes': [{'id': 'DUPLEX', 'label': 'Two-sided'}],
        'qualities': [{'id': 'NORMAL', 'label': 'Normal'}],
        'inputTrays': [{'id': 'TRAY1', 'label': 'Drawer 1'}],
        'orientations': [{'id': 'PORTRAIT', 'label': 'Portrait'}],
        'mediaTypes': [{'id': 'Auto', 'label': 'Auto'}],
        if (modes != null) 'pagesPerSheetModes': modes,
        'support': {'copies': 'limited', 'paperSize': 'available', 'tray': 'limited',
          'duplex': 'available', 'color': 'available', 'quality': 'available',
          'scaling': 'available', 'pageRange': 'available'},
        'defaults': {'protocol': 'IPP', 'copies': 1, 'orientation': 'PORTRAIT', 'paperSize': 'A4',
          'paperSource': 'TRAY1', 'quality': 'NORMAL', 'colorMode': 'MONO',
          'duplexMode': 'DUPLEX', 'scalingMode': 'Fit', 'mediaType': 'Auto'},
        'warnings': const <String>[], 'canSubmit': true,
        'catalog': {'matchType': 'exact_model', 'displayLabel': 'HP Laser 400'},
        'capabilityTruth': 'CONFIRMED', 'capabilitySource': 'ipp',
      };

  Future<TolbaBridge> mount(WidgetTester t, Map<String, dynamic> setup) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': [{'id': 'p1', 'displayName': 'Office LaserJet', 'model': 'Laser 400',
            'onlineState': 'ONLINE', 'readinessState': 'READY'}], 'jobs': const [], 'settings': const {}};
        case 'getPreviewState':
          return {'hasSource': true, 'previewKind': 'pdf', 'fileName': 'doc.pdf',
            'mimeType': 'application/pdf', 'sizeBytes': 2048, 'pageSelectionSupported': true,
            'totalPages': 10, 'selectedPages': const <int>[], 'pageRange': '1-10', 'canSubmit': true,
            'previewAvailable': true, 'userMessage': 'ok', 'technicalMessage': 'ok'};
        case 'getPrintSetupState': return setup;
        case 'getPrintPresets':
          return {'capabilitiesKnown': true, 'capabilityStamp': 's', 'customPresetAvailable': false,
            'presets': const <dynamic>[], 'storedPresets': const <dynamic>[]};
        case 'getDiscoveryHistory': return <dynamic>[];
        default: return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        bottomNavigationBar: const SizedBox(height: 80),
        body: Column(children: [
          const SizedBox(height: 80),
          Expanded(child: PrintSetupScreen(bridge: b, setSection: (_) {})),
        ]),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  Finder nupField() => find.byWidgetPredicate((w) =>
      w is DropdownButtonFormField<String> &&
      w.key is ValueKey<String> &&
      (w.key as ValueKey<String>).value.startsWith('setup-option-pagesPerSheet-'));

  testWidgets('a printer that reported no number-up modes still shows the row, and says why', (t) async {
    final b = await mount(t, payload());
    // The row is in the list even though it is below the fold: scroll it into view before reading it.
    final page = find.byType(Scrollable).first;
    final row = find.byKey(const ValueKey('setup-option-pagesPerSheet-readonly'));
    for (var i = 0; i < 40 && row.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(page, const Offset(0, -160));
      await t.pump(const Duration(milliseconds: 60));
    }
    expect(row, findsOneWidget, reason: 'the row exists; it used to vanish with the modes');
    expect(nupField(), findsNothing, reason: 'and no dropdown offers a value this printer never reported');
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    expect(find.text(l10n.setupPagesPerSheet), findsWidgets);
    expect(find.text('Not reported by this printer'), findsWidgets,
        reason: 'the same read-only line the finishing field draws');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('a printer that reported modes gets the picker, not the line', (t) async {
    final b = await mount(t, payload(modes: const [2, 4]));
    final page = find.byType(Scrollable).first;
    final field = nupField();
    for (var i = 0; i < 40 && field.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(page, const Offset(0, -160));
      await t.pump(const Duration(milliseconds: 60));
    }
    expect(field, findsOneWidget);
    expect(find.byKey(const ValueKey('setup-option-pagesPerSheet-readonly')), findsNothing);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
