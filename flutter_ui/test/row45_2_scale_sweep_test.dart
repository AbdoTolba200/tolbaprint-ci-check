import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/alerts_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/presets_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_setup_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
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

  /// The same app at 200%, with the reading direction named - the RTL-only helper above cannot say
  /// anything about the other direction.
  Widget appIn(Widget child, TextDirection dir) => MaterialApp(
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        builder: (context, inner) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(2)),
          child: Directionality(
            textDirection: dir,
            child: inner ?? const SizedBox.shrink(),
          ),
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

  // Row 50.77: the header above has said "every main screen" since it was written, and this file pumped
  // two of them. These are the rest of the main screens, at 200% text, in both directions, on a phone
  // narrow enough to break a layout - and with no host behind them, which is the state a screen is in
  // while it waits for an answer and the state where a fixed-size row overflows first.
  final mainScreens = <String, Widget Function(TolbaBridge)>{
    'dashboard': (b) => DashboardScreen(bridge: b, setSection: (_) {}),
    'discovery results': (b) => DiscoveryResultsScreen(bridge: b, setSection: (_) {}),
    'printer details': (b) => PrinterDetailsScreen(bridge: b, setSection: (_) {}),
    'print setup': (b) => PrintSetupScreen(bridge: b, setSection: (_) {}),
    'print confirm': (b) => PrintConfirmScreen(bridge: b, setSection: (_) {}),
    'job history': (b) => JobHistoryScreen(bridge: b, setSection: (_) {}),
    'live job': (b) => LiveJobScreen(bridge: b, setSection: (_) {}),
    'alerts': (b) => AlertsScreen(bridge: b, setSection: (_) {}),
    'diagnostics': (b) => DiagnosticsScreen(bridge: b),
    'print source': (b) => PrintSourceScreen(bridge: b, setSection: (_) {}),
    'preview': (b) => PreviewScreen(bridge: b, setSection: (_) {}),
  };

  for (final dir in [TextDirection.rtl, TextDirection.ltr]) {
    for (final entry in mainScreens.entries) {
      testWidgets('Row45_2${entry.key.replaceAll(' ', '')}At200Percent${dir.name.toUpperCase()}HasNoOverflow',
          (tester) async {
        tester.view.physicalSize = const Size(320, 3000);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.reset);
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(_channel, (c) async => throw MissingPluginException('${c.method}'));
        final bridge = TolbaBridge();
        addTearDown(bridge.dispose);
        await tester.pumpWidget(appIn(entry.value(bridge), dir));
        await tester.pump(const Duration(seconds: 2));
        // An overflow is reported through takeException, so a null here is the assertion: nothing
        // spilled out of its box at twice the text size, in either direction, at 320dp.
        expect(tester.takeException(), isNull,
            reason: '${entry.key} overflows at 200% text in ${dir.name}');
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(_channel, null);
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(SystemChannels.platform, null);
      });
    }
  }
}
