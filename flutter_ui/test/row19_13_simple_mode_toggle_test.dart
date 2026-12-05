import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 19.13: the Simple / Advanced control on the settings screen.
///
/// The row's proof is "changes mode and persists". The screen owns the first half: a tap on the pill
/// has to reach onSimpleModeChanged with the value the user picked. The second half is app.dart's
/// handler, which is exactly two calls - updateSimpleMode then setUiPrefs(simpleMode:) - at
/// app.dart:202-205. These tests run that same pair inside the callback and assert the host was
/// told, which is as far as a widget test can see; what the host does with the pref is native.
///
/// The rest of row 19.13 (both modes reading the same data, and the screen saying what the mode
/// does) is already covered in row19_13_mode_test.dart. What was missing is that nothing ever
/// tapped the control itself.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<(TolbaBridge, Map<String, Map<Object?, Object?>>)> boot() async {
    final calls = <String, Map<Object?, Object?>>{};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'setUiPrefs':
          calls['setUiPrefs'] =
              (c.arguments as Map<Object?, Object?>?) ?? const <Object?, Object?>{};
          return null;
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return (b, calls);
  }

  Future<void> pumpSettings(WidgetTester t, TolbaBridge b, Locale locale) async {
    t.view.physicalSize = const Size(400, 3000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: locale,
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: b,
          builder: (_, __) => SettingsScreen(
            bridge: b,
            // app.dart:202-205, the handler the shell actually passes in production.
            onSimpleModeChanged: (v) async {
              b.updateSimpleMode(v);
              await b.setUiPrefs(simpleMode: v);
            },
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
  }

  testWidgets('tapping Advanced changes the mode and tells the host to persist it', (t) async {
    final (b, calls) = await boot();
    final l = await AppLocalizations.delegate.load(const Locale('en'));
    b.updateSimpleMode(true);
    await pumpSettings(t, b, const Locale('en'));

    expect(find.text('Simple'), findsOneWidget);
    expect(find.text('Advanced'), findsOneWidget);
    expect(find.text(l.settingsModeSimpleNote), findsOneWidget);
    expect(
      calls.containsKey('setUiPrefs'),
      isFalse,
      reason: 'opening settings must not write a pref on its own',
    );

    await t.tap(find.text('Advanced'));
    await t.pump(const Duration(milliseconds: 400));

    expect(calls['setUiPrefs']!['simpleMode'], false);
    expect(find.text(l.settingsModeAdvancedNote), findsOneWidget);
    expect(find.text(l.settingsModeSimpleNote), findsNothing);

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('tapping Simple in Arabic goes back and persists true', (t) async {
    final (b, calls) = await boot();
    final l = await AppLocalizations.delegate.load(const Locale('ar'));
    b.updateSimpleMode(false);
    await pumpSettings(t, b, const Locale('ar'));

    expect(find.text(l.settingsModeAdvancedNote), findsOneWidget);

    await t.tap(find.text('مبسط'));
    await t.pump(const Duration(milliseconds: 400));

    expect(calls['setUiPrefs']!['simpleMode'], true);
    expect(find.text(l.settingsModeSimpleNote), findsOneWidget);
    expect(find.text(l.settingsModeAdvancedNote), findsNothing);

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
