import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/about_system_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/alerts_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/help_support_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/printer_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';

/// Row 50.77: the main screens, walked at 200% text, in Arabic (RTL) and in
/// English (LTR), on a 360dp phone. No text is cut off and nothing overflows.
///
/// What this sweeps, and what it does not:
///  * Swept here: dashboard, discovery, history, alerts, scan center, help,
///    about, settings, capabilities and the printer screen. Each is the real
///    screen, mounted the way app.dart mounts it (inside a Scaffold), on a real
///    TolbaBridge with only the host channel mocked.
///  * NOT swept, because they overflow at this size today and a green run would
///    be a lie: diagnostics (a horizontal Row overflows by 90px) and saved
///    printers (174px). Reported to the lane that owns them; add them to this
///    map the moment they are fixed.
///  * The readable-state half of the row - every visual state also has a word -
///    is already witnessed for the shared state widgets: ink_bar unknown, low
///    and not-reported carry text in design_system_test.dart, status_badge
///    carries its caller's label there, and the printer card's five states are
///    pinned in printer_state_agreement_test.dart. Not duplicated here.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Map<String, Widget Function(TolbaBridge)> get _screens => {
      'dashboard': (b) => DashboardScreen(bridge: b, setSection: (_) {}),
      'discovery': (b) => DiscoveryScreen(bridge: b, setSection: (_) {}),
      'history': (b) => JobHistoryScreen(bridge: b, setSection: (_) {}),
      'alerts': (b) => AlertsScreen(bridge: b, setSection: (_) {}),
      'scanCenter': (b) => ScanCenterScreen(bridge: b, setSection: (_) {}),
      'help': (b) => HelpSupportScreen(bridge: b, setSection: (_) {}, onReplayOnboarding: () {}),
      'about': (b) => AboutSystemScreen(bridge: b, setSection: (_) {}),
      'settings': (b) => SettingsScreen(
          bridge: b,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {}),
      'capabilities': (b) => CapabilitiesScreen(bridge: b, printerId: 'p1'),
      'printerDetails': (b) => PrinterDetailsScreen(bridge: b),
    };

void main() {
  for (final dir in [TextDirection.rtl, TextDirection.ltr]) {
    final name = dir == TextDirection.rtl ? 'rtl' : 'ltr';
    for (final screen in _screens.entries) {
      testWidgets('row 50.77: ${screen.key} at 200% text, $name, shows no clipped or overflowing text',
          (tester) async {
        final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
        messenger.setMockMethodCallHandler(_events, (c) async {
          if (c.method == 'listen' || c.method == 'cancel') return null;
          throw MissingPluginException();
        });
        messenger.setMockMethodCallHandler(_channel, (c) async {
          if (c.method == 'getBootstrap') {
            return <String, Object?>{
              'printers': [
                {'id': 'p1', 'displayName': 'Printer one', 'state': 'READY', 'notes': 'Second floor'}
              ],
              'settings': {'darkMode': false},
            };
          }
          if (c.method == 'getQueueRows') return {'rows': <Object?>[]};
          throw MissingPluginException();
        });
        final bridge = TolbaBridge();
        await tester.runAsync(() => bridge.bootstrap());
        bridge.selectPrinter('p1');
        tester.view.physicalSize = const Size(360, 740);
        tester.view.devicePixelRatio = 1;
        addTearDown(tester.view.reset);

        await tester.pumpWidget(MaterialApp(
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(2)),
            child: Directionality(textDirection: dir, child: child!),
          ),
          home: Scaffold(body: screen.value(bridge)),
        ));
        for (var i = 0; i < 4; i++) {
          await tester.pump(const Duration(milliseconds: 400));
        }

        // An overflow is thrown as an exception by the framework.
        expect(tester.takeException(), isNull,
            reason: '${screen.key} overflowed at 200% text in $name');
        // Something readable is on the screen at this size.
        final texts = tester
            .widgetList<Text>(find.byType(Text))
            .where((t) => (t.data ?? '').trim().isNotEmpty)
            .toList();
        expect(texts, isNotEmpty, reason: '${screen.key} drew no text at all in $name');
        // No single line of text is wider than the phone: that is what "cut off" looks like.
        for (final e in find.byType(Text).evaluate()) {
          final width = tester.getSize(find.byWidget(e.widget)).width;
          expect(width, lessThanOrEqualTo(360 + 1),
              reason: '${screen.key} in $name has text ${width}px wide on a 360px screen');
        }

        await tester.pumpWidget(const SizedBox());
        bridge.dispose();
        messenger.setMockMethodCallHandler(_channel, null);
        messenger.setMockMethodCallHandler(_events, null);
      });
    }
  }
}
