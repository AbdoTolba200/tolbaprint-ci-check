import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  // The bridge owns a periodic polling Timer, and flutter_test checks for pending timers
  // before tearDowns run, so the bridge is disposed at the END OF THE TEST BODY, not in
  // addTearDown (see printers_cluster_test.dart for the same idiom).
  TolbaBridge? _activeBridge;
  void disposeActiveBridge() {
    _activeBridge?.dispose();
    _activeBridge = null;
  }
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> pump(WidgetTester t, List<Map<String, dynamic>> printers, {String lang = 'en'}) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, (c) async {
      if (c.method == 'getBootstrap') {
        return {'printers': printers, 'jobs': <dynamic>[], 'settings': const {}};
      }
      throw MissingPluginException(c.method);
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    _activeBridge = bridge;
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: DashboardScreen(bridge: bridge, setSection: (AppSection _) {}),
    ));
    await t.pump(const Duration(seconds: 2));
  }

  Map<String, dynamic> p(String id, String state) => {'id': id, 'displayName': id, 'onlineState': state};

  for (final lang in ['en', 'ar']) {
    testWidgets('Row19_12DashboardShowsAReasonForEverySectionWithNoData_$lang', (t) async {
      await pump(t, const [], lang: lang);
      final l = AppLocalizations.of(t.element(find.byType(DashboardScreen)));
      // printers: empty state with the discovery action
      expect(find.text(l.dashEmptyPrintersTitle), findsOneWidget);
      // current jobs: its own section, not removed
      expect(find.text(l.dashActiveJobsTitle), findsNWidgets(2)); // the count tile and the section header
      expect(find.byKey(const ValueKey('dash-active-empty')), findsOneWidget);
      // last jobs
      expect(find.text(l.dashSectionRecentJobs), findsOneWidget);
      expect(find.text(l.dashNoJobsTitle), findsOneWidget);
      // alerts
      expect(find.text(l.dashSectionAlerts), findsWidgets); // section header (the count tile may repeat the word)
      expect(find.text(l.alertsEmpty), findsOneWidget);
      // the count tiles still show (as zero), not hidden
      expect(find.byKey(const ValueKey('dash-stat-unavailable')), findsOneWidget);
      disposeActiveBridge();
    });
  }
}
