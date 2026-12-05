import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<AppLocalizations> pump(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 6000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async => throw MissingPluginException('${c.method}'));
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null);
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: SettingsScreen(bridge: bridge, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {})),
    ));
    await t.pump(const Duration(seconds: 2));
    return AppLocalizations.of(t.element(find.byType(SettingsScreen)));
  }

  testWidgets('Row20_2SettingsScreenHasLanguageThemeModeDiscoveryPrintingAiAndData', (t) async {
    final l = await pump(t);
    // present today: Language, Theme, Simple/Advanced, Discovery, Printing (notification events), AI, Data management
    expect(find.text(l.settingsAppearance), findsWidgets);
    expect(find.text(l.settingsGroupDiscovery), findsWidgets);
    expect(find.text(l.settingsGroupPrinting), findsWidgets);
    expect(find.text(l.settingsGroupAi), findsWidgets);
    expect(find.text(l.exportTitle), findsWidgets);
    expect(find.byType(SettingsScreen), findsOneWidget);
  });

  testWidgets('Row20_3ExportAndImportAndBackupRowsExist', (t) async {
    final l = await pump(t);
    expect(find.text(l.exportTitle), findsWidgets);
    expect(find.text(l.exportKindPrintersJson), findsWidgets);
    expect(find.text(l.exportKindBackup), findsWidgets);
    expect(find.text(l.importTitle), findsWidgets);
  });

  testWidgets('Row20_2DefaultPrinterRowHiddenWhenHostReportsNoPrinters', (t) async {
    await pump(t);
    expect(find.byKey(const ValueKey('settings-default-printer')), findsNothing);
  });

  testWidgets('Row20_2ChoosingADefaultPrinterCallsSetDefaultPrinterWithThatId', (t) async {
    t.view.physicalSize = const Size(800, 6000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      if (c.method == 'getPrinters') {
        return <dynamic>[
          {'id': 'p1', 'displayName': 'Office HP', 'isDefault': true},
          {'id': 'p2', 'displayName': 'Brother', 'isDefault': false},
        ];
      }
      if (c.method == 'setDefaultPrinter') {
        calls.add('${(c.arguments as Map)['printerId']}');
        return {'ok': true};
      }
      throw MissingPluginException(c.method);
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null);
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await bridge.refreshData();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: SettingsScreen(bridge: bridge, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {})),
    ));
    await t.pump(const Duration(seconds: 2));
    expect(find.byKey(const ValueKey('settings-default-printer')), findsOneWidget);
    await t.tap(find.byType(DropdownButtonFormField<String>).first);
    await t.pump(const Duration(milliseconds: 500));
    await t.tap(find.text('Brother').last);
    await t.pump(const Duration(milliseconds: 500));
    expect(calls, ['p2']);
  });

  // Items in the 20.2 list that the screen has no control for today. Each needs a host setting
  // that does not exist in the bridge contract, so no control is invented for it.
  test('Row20_2GapsDefaultPrinterNetworkScanJobRetentionDiagnosticsEntry', () {},
      skip: 'Not on the settings screen: network scan settings, job retention (no bridge method found), diagnostics entry (it is an app-shell destination)');
  test('Row20_3GapSeparateExportSettingsImportSettingsAndPrinterProfilesFiles', () {},
      skip: 'Host exportData kinds today: printersJson, jobsCsv, jobsJson, jobsHtml, backup. No settings-only or profiles-only kind; secret-free export is a host guarantee not provable in Dart');
}
