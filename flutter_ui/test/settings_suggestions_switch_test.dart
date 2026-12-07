// 50.42: suggestions can be switched off from Settings, and the screen never
// shows a save that did not land.
//
// These tests mount the real SettingsScreen over a mocked channel, so the
// switch has to be on that screen: replace the `_buildA11ySection` call in
// settings_screen.dart with an empty box and both tests below fail by name.
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  late Map<String, Map<Object?, Object?>> calls;
  late bool failSave;

  setUp(() {
    calls = <String, Map<Object?, Object?>>{};
    failSave = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      final args = call.arguments is Map
          ? Map<Object?, Object?>.from(call.arguments as Map)
          : <Object?, Object?>{};
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': <Map<String, dynamic>>[],
            'jobs': <Map<String, dynamic>>[],
            'settings': <String, dynamic>{'suggestionsEnabled': true},
          };
        case 'saveAppSettings':
          if (failSave) {
            throw PlatformException(code: 'SAVE_FAILED', message: 'disk full');
          }
          calls['saveAppSettings'] = args;
          // The real host answers with the settings snapshot it stored. A null
          // answer means "nothing was stored", which is now reported as a failed
          // save (the case below tests exactly that host), so a save that is
          // meant to land has to come back the way the host sends it.
          return <String, dynamic>{
            'suggestionsEnabled': args['suggestionsEnabled'] ?? true,
          };
        case 'getAiKeyStatus':
          return <String, dynamic>{
            'ok': true,
            'hasKey': false,
            'providerId': 'gemini',
          };
        case 'getWebServiceState':
          return <String, dynamic>{
            'ok': true,
            'webService': {
              'enabled': false,
              'running': false,
              'url': 'http://127.0.0.1:18737',
            },
          };
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpSettings(WidgetTester t, TolbaBridge bridge) async {
    t.view.physicalSize = const Size(800, 9000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: AnimatedBuilder(
        animation: bridge,
        builder: (context, _) => Scaffold(
          body: SettingsScreen(
            bridge: bridge,
            onSimpleModeChanged: (_) async {},
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
      ),
    ));
    await t.pump();
    await t.pump(const Duration(seconds: 1));
  }

  SwitchListTile switchAt(WidgetTester t) =>
      t.widget<SwitchListTile>(find.byKey(const Key('settings.suggestions')));

  testWidgets('50.42: the settings screen turns suggestions off and stores it',
      (t) async {
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await pumpSettings(t, bridge);
    final sw = find.byKey(const Key('settings.suggestions'));
    expect(sw, findsOneWidget,
        reason: 'the switch belongs on the settings screen');
    expect(switchAt(t).value, isTrue);
    await t.ensureVisible(sw);
    await t.tap(sw);
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(calls['saveAppSettings']?['suggestionsEnabled'], isFalse,
        reason: 'off is what the host has to store');
    expect(switchAt(t).value, isFalse);
    expect(find.byKey(const Key('settings.suggestions.saveFailed')), findsNothing);
    bridge.dispose();
  });

  testWidgets('50.42: a save that does not land rolls the switch back',
      (t) async {
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await pumpSettings(t, bridge);
    final sw = find.byKey(const Key('settings.suggestions'));
    expect(switchAt(t).value, isTrue);
    failSave = true;
    await t.ensureVisible(sw);
    await t.tap(sw);
    await t.pump();
    await t.pump(const Duration(milliseconds: 300));
    expect(find.byKey(const Key('settings.suggestions.saveFailed')),
        findsOneWidget,
        reason: 'a save that failed has to say so');
    // The banner the screen shows is the app's own sentence, with the bridge's
    // words under it: an English banner inside an Arabic screen is the wart
    // this line prevents.
    expect(find.textContaining('تعذر حفظ الإعدادات'), findsOneWidget);
    expect(switchAt(t).value, isTrue,
        reason: 'nothing was stored, so the switch must not show it as off');
    bridge.dispose();
  });
}
