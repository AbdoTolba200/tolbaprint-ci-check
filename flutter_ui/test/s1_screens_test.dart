import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/alerts_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/app_shell.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/web_service_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_state.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/gradient_hero.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/premium_widgets.dart';

/// S1 cluster acceptance tests (shell back handling, nav badge, alerts
/// severity filter, dashboard default-printer selection + select-before-print,
/// web service control).
///
/// FIXTURE NOTES (confined to test/):
///  - The bridge under test is a real TolbaBridge hydrated through mocked
///    MethodChannel calls that return clearly-labeled fixture payloads — the
///    same idiom as bridge_v2_test. Alerts/jobs/prints derive through the real
///    bridge code paths; nothing is injected into private state.
///  - No pumpAndSettle is used over shimmering skeletons; the fixtures below
///    settle (finite entrance animations only).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  void setMockHandler(Map<String, Object? Function()> responses) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      final responder = responses[call.method];
      return responder?.call();
    });
  }

  Widget harness(Widget child) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: child,
    );
  }

  /// The web service screen always renders inside the shell's Scaffold in
  /// production (snackbars) — mirror that here.
  Widget scaffoldHarness(Widget child) => harness(Scaffold(body: child));

  /// Shell harness mirroring app.dart's section state (same idiom as
  /// widget_shell_test).
  Widget shellHarness({required AppSection initialSection, required TolbaBridge bridge}) {
    return _ShellHarness(initialSection: initialSection, bridge: bridge);
  }

  group('Shell back behavior (PopScope + visible affordance)', () {
    testWidgets('back affordance shows on secondary sections and returns Home',
        (tester) async {
      await tester.pumpWidget(shellHarness(
        initialSection: AppSection.alerts,
        bridge: TolbaBridge(),
      ));
      await tester.pumpAndSettle();

      expect(find.text('page:alerts'), findsOneWidget);
      expect(find.byKey(const Key('shell-back')), findsOneWidget);

      await tester.tap(find.byKey(const Key('shell-back')));
      await tester.pumpAndSettle();

      expect(find.text('page:dashboard'), findsOneWidget);
      expect(find.byKey(const Key('shell-back')), findsNothing);
    });

    testWidgets('system back from a secondary section returns Home', (tester) async {
      await tester.pumpWidget(shellHarness(
        initialSection: AppSection.liveJob,
        bridge: TolbaBridge(),
      ));
      await tester.pumpAndSettle();

      expect(find.text('page:liveJob'), findsOneWidget);

      // The Android back gesture / handlePopRoute path.
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text('page:dashboard'), findsOneWidget);
    });

    testWidgets('no back affordance on Home (back there closes the app)', (tester) async {
      await tester.pumpWidget(shellHarness(
        initialSection: AppSection.dashboard,
        bridge: TolbaBridge(),
      ));
      await tester.pumpAndSettle();

      expect(find.text('page:dashboard'), findsOneWidget);
      expect(find.byKey(const Key('shell-back')), findsNothing);
    });

    testWidgets('critical alerts badge shows the real derived count on Home',
        (tester) async {
      tester.view.physicalSize = const Size(400, 800);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'p-dead',
                'displayName': 'Dead Laser',
                'onlineState': 'OFFLINE',
                'recommendedAction': 'تحقق من التوصيل',
              },
              {
                'id': 'p-ok',
                'displayName': 'Healthy Ink',
                'onlineState': 'ONLINE',
                'recommendedAction': 'فحص مستوى الحبر',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();
      expect(bridge.alerts.length, 2);
      expect(bridge.alerts.where((a) => a.severity == 'critical').length, 1);

      await tester.pumpWidget(shellHarness(
        initialSection: AppSection.dashboard,
        bridge: bridge,
      ));
      await tester.pumpAndSettle();

      // Compact bottom nav: Home icon carries the critical count badge.
      expect(find.text('1'), findsOneWidget);
    });
  });

  group('AlertsScreen severity filter', () {
    testWidgets('groups all severities and filters to the selected pill',
        (tester) async {
      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'p1',
                'displayName': 'Critical Laser',
                'onlineState': 'OFFLINE',
                'recommendedAction': 'أعد تشغيل الطابعة',
              },
              {
                'id': 'p2',
                'displayName': 'Warning Inkjet',
                'onlineState': 'UNKNOWN',
                'recommendedAction': 'افحص الحبر',
              },
              {
                'id': 'p3',
                'displayName': 'Info OfficeJet',
                'onlineState': 'ONLINE',
                'recommendedAction': 'جرّب صفحة اختبار',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();
      expect(bridge.alerts.length, 3);

      await tester.pumpWidget(harness(AlertsScreen(
        bridge: bridge,
        setSection: (_) {},
      )));
      await tester.pumpAndSettle();

      // Grouped headers in urgency order with real counts.
      expect(find.text('حرج • 1'), findsOneWidget);
      expect(find.text('تحذير • 1'), findsOneWidget);
      expect(find.text('معلومة • 1'), findsOneWidget);
      // Severity chips use the arb severity labels.
      expect(find.text('حرج'), findsWidgets);

      // The severity pill row comes before the cards, so .first is the pill.
      await tester.tap(find.text('تحذير').first);
      await tester.pumpAndSettle();

      expect(find.text('تحذير • 1'), findsOneWidget);
      expect(find.text('حرج • 1'), findsNothing);
      expect(find.text('معلومة • 1'), findsNothing);
      expect(find.text('Warning Inkjet'), findsOneWidget);
      expect(find.text('Critical Laser'), findsNothing);
    });

    testWidgets('jump-to-printer action selects the alert printer before navigating',
        (tester) async {
      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'p-target',
                'displayName': 'Critical Laser',
                'onlineState': 'OFFLINE',
                'recommendedAction': 'أعد تشغيل الطابعة',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();

      final sections = <AppSection>[];
      await tester.pumpWidget(harness(AlertsScreen(
        bridge: bridge,
        setSection: sections.add,
      )));
      await tester.pumpAndSettle();

      await tester.tap(find.byType(ActionChip));
      await tester.pumpAndSettle();

      expect(bridge.selectedPrinterId, 'p-target');
      expect(sections, [AppSection.printerDetails]);
    });

    testWidgets('jump action on a deleted printer shows honest feedback and '
        'never navigates to a dead details screen', (tester) async {
      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'p-gone',
                'displayName': 'Vanished Laser',
                'onlineState': 'OFFLINE',
                'recommendedAction': 'أعد تشغيل الطابعة',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();

      final sections = <AppSection>[];
      // The shell Scaffold carries the ScaffoldMessenger snackbars in
      // production — mirror that here (the harness below mounts inside one).
      await tester.pumpWidget(harness(Scaffold(
        body: AlertsScreen(
          bridge: bridge,
          setSection: sections.add,
        ),
      )));
      await tester.pumpAndSettle();
      expect(find.byType(ActionChip), findsOneWidget);

      // The printer disappears from live state AFTER the alert was rendered
      // (the screen itself does not rebuild — exactly the stale-id race the
      // guard exists for: tap uses the closure captured at last build).
      setMockHandler({
        'getPrinters': () => <Map>[],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();
      expect(bridge.alerts, isEmpty); // truth re-derived; card still on screen

      await tester.tap(find.byType(ActionChip));
      await tester.pumpAndSettle();

      // Stale-id guard: no navigation, no selection — an honest message instead.
      expect(sections, isEmpty);
      expect(bridge.selectedPrinterId, isNull);
      expect(find.textContaining('لم تعد موجودة'), findsOneWidget);
      // Drain the snackbar lifecycle so no timer lingers at test end.
      await tester.pump(const Duration(seconds: 6));
      await tester.pump(const Duration(milliseconds: 500));
    });
  });

  group('DashboardScreen default printer + select-before-print', () {
    testWidgets('hero shows the flagged default printer and Print selects it first',
        (tester) async {
      tester.view.physicalSize = const Size(800, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'p1-not-default',
                'displayName': 'First In List',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
              },
              {
                'id': 'p2-default',
                'displayName': 'Office Default',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
                'isDefault': true,
                'ipAddress': '192.168.1.66',
                'recommendedAction': 'الحبر منخفض — جرّب صفحة اختبار',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();

      final sections = <AppSection>[];
      await tester.pumpWidget(harness(DashboardScreen(
        bridge: bridge,
        setSection: sections.add,
      )));
      await tester.pumpAndSettle();

      // The flagged default printer drives the hero (not printers.first).
      // The same name also legitimately appears in the alerts preview (the
      // printer's recommendedAction derives one alert) — scope to the hero.
      expect(
        find.descendant(
          of: find.byType(GradientHeroCard),
          matching: find.text('Office Default'),
        ),
        findsOneWidget,
      );
      expect(find.text('الطابعة الافتراضية'), findsOneWidget);
      expect(find.text('First In List'), findsNothing);
      // Honest connection truth from the payload.
      expect(find.text('192.168.1.66'), findsOneWidget);
      // Real recommendedAction renders as an inline banner (the same text also
      // appears in the alerts preview — scope to the banner).
      expect(
        find.descendant(
          of: find.byType(InlineBanner),
          matching: find.text('الحبر منخفض — جرّب صفحة اختبار'),
        ),
        findsOneWidget,
      );

      // THE FIX: Print selects the hero printer BEFORE navigating.
      await tester.tap(find.byKey(const Key('dash-hero-print')));
      await tester.pump();
      expect(bridge.selectedPrinterId, 'p2-default');
      expect(sections, [AppSection.printSource]);

      // Details action also selects the same printer.
      await tester.tap(find.byKey(const Key('dash-hero-details')));
      await tester.pump();
      expect(bridge.selectedPrinterId, 'p2-default');
      expect(sections, [AppSection.printSource, AppSection.printerDetails]);
    });

    testWidgets('hero Print with no flagged default selects the fallback printer',
        (tester) async {
      tester.view.physicalSize = const Size(800, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => [
              {
                'id': 'only-printer',
                'displayName': 'Solo Laser',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
              },
            ],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();

      final sections = <AppSection>[];
      await tester.pumpWidget(harness(DashboardScreen(
        bridge: bridge,
        setSection: sections.add,
      )));
      await tester.pumpAndSettle();

      // Honest fallback labeling — never claims "default".
      expect(find.text('الطابعة الافتراضية'), findsNothing);
      expect(find.text('الطابعة الحالية'), findsOneWidget);

      await tester.tap(find.byKey(const Key('dash-hero-print')));
      await tester.pump();
      expect(bridge.selectedPrinterId, 'only-printer');
      expect(sections, [AppSection.printSource]);
    });
  });

  group('DashboardScreen with zero printers (empty-data guards)', () {
    testWidgets('quick actions still navigate and the hero offers Discover — '
        'no .first crash, no fake printer', (tester) async {
      tester.view.physicalSize = const Size(800, 2600);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final bridge = TolbaBridge();
      setMockHandler({
        'getPrinters': () => <Map>[],
        'getJobs': () => <Map>[],
        'getDiscoveryState': () => {'phase': 'connected'},
      });
      await bridge.refreshData();

      final sections = <AppSection>[];
      await tester.pumpWidget(harness(DashboardScreen(
        bridge: bridge,
        setSection: sections.add,
      )));
      await tester.pumpAndSettle();

      // Honest empty states, asserted one section at a time by what that
      // section says rather than by how many EmptyState widgets exist. A count
      // breaks when a new section is added, which is not a regression, and it
      // cannot say which section lost its empty state.
      final l = AppLocalizations.of(tester.element(find.byType(DashboardScreen)));
      expect(find.text(l.dashEmptyPrintersTitle), findsOneWidget);
      expect(find.byKey(const ValueKey('dash-active-empty')), findsOneWidget);
      expect(find.text(l.dashNoJobsTitle), findsOneWidget);
      expect(find.text(l.alertsEmpty), findsOneWidget);
      expect(find.text('اكتشف الطابعات'), findsOneWidget);

      // Quick Print with an empty printers list must still be a plain,
      // safe navigation (the print flow degrades honestly downstream —
      // never a crash on printers.first).
      await tester.tap(find.text('طباعة سريعة'));
      await tester.pump();
      expect(sections, [AppSection.printSource]);

      await tester.tap(find.text('اكتشاف طابعة'));
      await tester.pump();
      expect(sections, [AppSection.printSource, AppSection.discovery]);
    });
  });

  group('WebServiceScreen stuck-call rescue (button-gating channel timeouts)', () {
    testWidgets('refresh button stuck on a hung channel call resets after the '
        '20s budget and surfaces the failure honestly', (tester) async {
      final bridge = TolbaBridge();
      // Never completes: simulates a wedged native call. (Leaving the channel
      // unhandled would hang the test messenger forever — the completer keeps
      // the future pending instead.)
      final neverAnswers = Completer<Map<dynamic, dynamic>>();
      setMockHandler({
        'getWebServiceState': () => neverAnswers.future,
      });

      await tester.pumpWidget(scaffoldHarness(WebServiceScreen(bridge: bridge)));
      await tester.pump();

      // Refresh is disabled while its call is in flight.
      final refresh = tester.widget<IconButton>(find.byKey(const Key('web-refresh')));
      expect(refresh.onPressed, isNull);

      // Past the 20s budget the control resets and the banner says so.
      await tester.pump(const Duration(seconds: 21));
      await tester.pump();
      final refreshAfter = tester.widget<IconButton>(find.byKey(const Key('web-refresh')));
      expect(refreshAfter.onPressed, isNotNull);
      // The banner carries the refresh sentence, exactly, and no timeout text. A refresh that fails is not a start
      // that fails, so this is its own sentence rather than the start/stop one.
      expect(find.text('تعذر تحديث حالة الخدمة.'), findsOneWidget);
      // Drain late-mounted entrance timers so no timer lingers.
      await tester.pump(const Duration(seconds: 6));
      await tester.pumpAndSettle();
    });

    testWidgets('toggle button stuck on a hung start call resets after the '
        '20s budget with honest feedback', (tester) async {
      final bridge = TolbaBridge();
      final neverAnswers = Completer<Map<dynamic, dynamic>>();
      setMockHandler({
        'setWebServiceEnabled': () => neverAnswers.future,
      });

      await tester.pumpWidget(scaffoldHarness(WebServiceScreen(bridge: bridge)));
      await tester.pump();

      // Nothing you cannot see takes a tap, and the entrance is what makes the control real: the toggle's card sits
      // at zero opacity until its stagger fires and its fade runs, and a tap in that window is dropped on purpose.
      // So the clock moves past the stagger, then past the fade, before the tap below.
      await tester.pump(const Duration(milliseconds: 100));
      await tester.pump(const Duration(milliseconds: 200));

      await tester.tap(find.byKey(const Key('web-toggle')));
      await tester.pump();
      final toggle = tester.widget<PremiumButton>(find.byKey(const Key('web-toggle')));
      expect(toggle.onPressed, isNull); // busy

      await tester.pump(const Duration(seconds: 21));
      await tester.pump();

      final toggleAfter = tester.widget<PremiumButton>(find.byKey(const Key('web-toggle')));
      expect(toggleAfter.onPressed, isNotNull); // never stuck again
      // The translated sentence surfaces twice: the critical banner AND the webStartFailed snackbar. The timeout
      // text itself is a developer detail and stays off the screen.
      expect(find.text('تعذر تشغيل الخدمة.'), findsNWidgets(2));
      // Drain the snackbar lifecycle (4s dismiss + exit animation) and the
      // late-mounted entrance timers — no timer may linger at test end.
      await tester.pump(const Duration(seconds: 6));
      await tester.pumpAndSettle();
    });
  });

  group('WebServiceScreen real control', () {
    testWidgets('renders live state, URL/port tiles, and toggles through the bridge',
        (tester) async {
      final bridge = TolbaBridge();
      setMockHandler({
        'getWebServiceState': () => {
              'ok': true,
              'webService': {
                'enabled': true,
                'running': true,
                'url': 'http://192.168.1.5:18737',
                'port': 18737,
                'connectedClients': 2,
              },
            },
        'setWebServiceEnabled': () => {
              'ok': true,
              'webService': {
                'enabled': false,
                'running': false,
                'url': 'http://192.168.1.5:18737',
                'port': null,
                'connectedClients': 0,
              },
            },
      });

      await tester.pumpWidget(scaffoldHarness(WebServiceScreen(bridge: bridge)));
      await tester.pumpAndSettle();

      // Live state from getWebServiceState.
      expect(find.text('http://192.168.1.5:18737'), findsOneWidget);
      expect(find.text('18737'), findsOneWidget);
      expect(find.text('تعمل الآن'), findsOneWidget); // running badge label
      expect(find.text('إيقاف الخدمة'), findsOneWidget); // stop CTA

      // Toggle → setWebServiceEnabled(false) → honest stopped/disabled state.
      await tester.tap(find.byKey(const Key('web-toggle')));
      await tester.pumpAndSettle();

      expect(find.text('معطلة'), findsOneWidget);
      expect(find.text('تشغيل الخدمة'), findsOneWidget);
      // Unknown port stays unknown — never guessed from the URL.
      expect(find.text('غير معروف'), findsOneWidget);
    });

    testWidgets('degrades honestly when the host predates the V2 methods',
        (tester) async {
      final bridge = TolbaBridge();
      // Simulate an installed host without the V2 methods: the channel throws
      // MissingPluginException exactly like an old host would. (Leaving the
      // channel unhandled would hang the test messenger forever.)
      setMockHandler({
        'getWebServiceState': () =>
            throw MissingPluginException('method not implemented on host'),
      });

      await tester.pumpWidget(scaffoldHarness(WebServiceScreen(bridge: bridge)));
      await tester.pumpAndSettle();

      expect(find.text('هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً.'),
          findsOneWidget);
      // The screen still renders the ambient state honestly.
      expect(find.byKey(const Key('web-toggle')), findsOneWidget);
    });
  });
}

/// Stateful shell harness mirroring app.dart (same idiom as widget_shell_test).
class _ShellHarness extends StatefulWidget {
  const _ShellHarness({required this.initialSection, required this.bridge});

  final AppSection initialSection;
  final TolbaBridge bridge;

  @override
  State<_ShellHarness> createState() => _ShellHarnessState();
}

class _ShellHarnessState extends State<_ShellHarness> {
  late AppSection _section = widget.initialSection;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: TolbaAppShell(
        bridge: widget.bridge,
        destinations: AppDestination.defaultSet,
        activeSection: _section,
        pageBuilder: (context, section) => Text('page:${section.name}'),
        setSection: (section) => setState(() => _section = section),
      ),
    );
  }
}
