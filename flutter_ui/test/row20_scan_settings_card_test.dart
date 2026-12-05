import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/scan_settings_card.dart';

// Row 20.2, network scan settings. The widget tests mount the card alone, so they prove the card
// and nothing else. The screen test mounts the real SettingsScreen over a mocked bridge channel and
// fails by name if the card is removed from the screen.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

AppSettingsVm _settings({bool reported = true}) => AppSettingsVm.fromMap({
      'darkMode': false,
      if (reported) ...{'defaultSubnet': '192.168.1', 'scanStart': 1, 'scanEnd': 254, 'timeoutMs': 350},
    });

Widget _card(
  AppSettingsVm s,
  Future<SettingsSaveOutcome> Function({String? defaultSubnet, int? scanStart, int? scanEnd, int? scanTimeoutMs}) onSave,
) =>
    MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(child: ScanSettingsCard(settings: s, onSave: onSave, languageCode: 'en')),
      ),
    );

String _text(WidgetTester t, String key) => t.widget<TextField>(find.byKey(Key(key))).controller!.text;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('reported values fill the fields and missing ones stay empty with "Not reported"', (t) async {
    await t.pumpWidget(_card(_settings(), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async => SettingsSaveOutcome.saved));
    expect(_text(t, 'scan-subnet'), '192.168.1');
    expect(_text(t, 'scan-start'), '1');
    expect(_text(t, 'scan-end'), '254');
    expect(_text(t, 'scan-timeout'), '350');
    await t.pumpWidget(const SizedBox());
    await t.pumpWidget(_card(_settings(reported: false), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async => SettingsSaveOutcome.saved));
    await t.pump();
    expect(_text(t, 'scan-start'), '');
    expect(_text(t, 'scan-timeout'), '');
    expect(find.text('Not reported'), findsNWidgets(4));
  });

  testWidgets('Apply sends only the field that changed', (t) async {
    final calls = <Map<String, Object?>>[];
    await t.pumpWidget(_card(_settings(), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async {
      calls.add({'s': defaultSubnet, 'a': scanStart, 'e': scanEnd, 't': scanTimeoutMs});
      return SettingsSaveOutcome.saved;
    }));
    await t.enterText(find.byKey(const Key('scan-timeout')), '800');
    await t.tap(find.byKey(const Key('scan-apply')));
    await t.pump();
    expect(calls, [
      {'s': null, 'a': null, 'e': null, 't': 800}
    ]);
    expect(find.text('Saved.'), findsOneWidget);
  });

  testWidgets('a change the host did not store says so and the field goes back to the stored value', (t) async {
    await t.pumpWidget(_card(_settings(), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async => SettingsSaveOutcome.notStored));
    await t.enterText(find.byKey(const Key('scan-end')), '100');
    await t.tap(find.byKey(const Key('scan-apply')));
    await t.pump();
    expect(find.byKey(const Key('scan-result')), findsOneWidget);
    expect(find.textContaining('did not keep'), findsOneWidget);
    expect(find.text('Saved.'), findsNothing);
    expect(_text(t, 'scan-end'), '254');
  });

  testWidgets('a failed write says it failed and restores the field', (t) async {
    await t.pumpWidget(_card(_settings(), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async => throw StateError('x')));
    await t.enterText(find.byKey(const Key('scan-start')), '5');
    await t.tap(find.byKey(const Key('scan-apply')));
    await t.pump();
    expect(find.text('Could not save.'), findsOneWidget);
    expect(_text(t, 'scan-start'), '1');
  });

  testWidgets('a number with leading zeros is refused before anything is sent, and an unchanged form sends nothing', (t) async {
    var calls = 0;
    await t.pumpWidget(_card(_settings(), ({defaultSubnet, scanStart, scanEnd, scanTimeoutMs}) async {
      calls++;
      return SettingsSaveOutcome.saved;
    }));
    await t.enterText(find.byKey(const Key('scan-timeout')), '007');
    await t.tap(find.byKey(const Key('scan-apply')));
    await t.pump();
    expect(find.text('Enter whole numbers only.'), findsOneWidget);
    expect(calls, 0);
    await t.enterText(find.byKey(const Key('scan-timeout')), '350');
    await t.tap(find.byKey(const Key('scan-apply')));
    await t.pump();
    expect(calls, 0);
    expect(find.byKey(const Key('scan-result')), findsNothing);
  });

  testWidgets('the settings screen shows the card with the values the host reported and reports a refused write', (t) async {
    t.view.physicalSize = const Size(800, 9000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final saves = <Map<dynamic, dynamic>>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('com.mtolba.printerhubpro/events'), (c) async => null); // listen/cancel answer null: the bridge stays on polling
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      Map<String, dynamic> settings() => {
            'darkMode': false,
            'languageCode': 'en',
            'defaultSubnet': '10.0.0',
            'scanStart': 2,
            'scanEnd': 200,
            'timeoutMs': 500,
          };
      if (call.method == 'getBootstrap') {
        return {'printers': <dynamic>[], 'jobs': <dynamic>[], 'settings': settings(), 'preview': <String, dynamic>{}};
      }
      if (call.method == 'saveAppSettings') {
        saves.add(call.arguments as Map<dynamic, dynamic>);
        return settings(); // a host that ignores the keys
      }
      if (call.method == 'getPreviewState') return <String, dynamic>{};
      throw MissingPluginException('no mock for ${call.method}');
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('com.mtolba.printerhubpro/events'), null);
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SettingsScreen(bridge: bridge, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {}),
        ),
      ));
      await t.pump(const Duration(seconds: 2));
      expect(find.byKey(const Key('scan-settings-card')), findsOneWidget);
      expect(_text(t, 'scan-subnet'), '10.0.0');
      expect(_text(t, 'scan-start'), '2');
      await t.ensureVisible(find.byKey(const Key('scan-apply')));
      await t.enterText(find.byKey(const Key('scan-start')), '9');
      await t.tap(find.byKey(const Key('scan-apply')));
      await t.pump(const Duration(milliseconds: 300));
      expect(saves.any((m) => m['scanStart'] == 9), isTrue);
      expect(find.textContaining('did not keep'), findsOneWidget);
      expect(_text(t, 'scan-start'), '2');
    } finally {
      // The bridge owns timers: unmount first, then dispose, inside the test body.
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  });
}
