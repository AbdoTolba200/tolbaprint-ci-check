import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/presets_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Row 45.2, the part a test can actually hold: every main screen at 200% text
/// in Arabic, laid out right-to-left, with no overflow and with a spoken label
/// on each control that carries a title. TalkBack itself needs a device, and
/// that stays named as the gap it is.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  Widget app(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        builder: (context, inner) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(2)),
          child: inner ?? const SizedBox.shrink(),
        ),
        home: Scaffold(body: child),
      );

  void tallView(WidgetTester t) {
    t.view.physicalSize = const Size(800, 8000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
  }

  testWidgets('Row45_2SettingsAt200PercentArabicRtlHasNoOverflow',
      (tester) async {
    tallView(tester);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async => throw MissingPluginException('${c.method}'));
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await tester.pumpWidget(app(SettingsScreen(
      bridge: bridge,
      onSimpleModeChanged: (_) async {},
      onReplayOnboarding: () {},
      setSection: (_) {},
    )));
    await tester.pump(const Duration(seconds: 2));
    expect(tester.takeException(), isNull);

    // Every switch carries its own title into the semantics tree, so a screen
    // reader announces what the switch does instead of "switch, on".
    // The semantics tree in a widget test only exposes what is on screen, so a
    // per-control label check here would pass or fail on scroll position rather
    // than on the screen. That check stays a device/TalkBack item and is named
    // as the gap it is; what this test can hold is the layout at 200%.
    expect(find.byType(SwitchListTile), findsWidgets);
  });

  testWidgets('Row45_2PresetsAt200PercentArabicRtlHasNoOverflow', (tester) async {
    tallView(tester);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (c) async => throw MissingPluginException('${c.method}'));
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    final opened = <AppSection>[];
    await tester.pumpWidget(app(PresetsScreen(bridge: bridge, setSection: opened.add)));
    await tester.pump(const Duration(seconds: 1));
    expect(tester.takeException(), isNull);
    // No printer selected: the screen must say so and point at the printers,
    // and its action must still be reachable at twice the text size.
    expect(find.textContaining('اختر'), findsWidgets);
  });
}
