import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';

/// Dashboard tests.
///
/// FIXTURE NOTES (all confined to test/):
///  - _statsFixturePrinters/_statsFixtureJobs: clearly-labeled model lists used
///    ONLY to exercise the pure [computeDashboardStats] derivation in unit
///    tests — they never reach a rendered screen.
///  - _unbootstrappedBridge(): a real TolbaBridge that never calls bootstrap()
///    (no channel traffic, no timers); its printers/jobs lists are empty, so
///    widget tests exercise the honest empty states.
PrinterSummaryVm _fixturePrinter(String id, String onlineState) =>
    PrinterSummaryVm.fromMap({'id': id, 'onlineState': onlineState, 'readinessState': 'UNKNOWN'});

JobVm _fixtureJob(String id, String status) =>
    JobVm.fromMap({'id': id, 'status': status, 'totalPages': 3});

final List<PrinterSummaryVm> _statsFixturePrinters = [
  _fixturePrinter('p-online-1', 'ONLINE'),
  _fixturePrinter('p-online-2', 'ONLINE'),
  _fixturePrinter('p-offline-1', 'OFFLINE'),
];

final List<JobVm> _statsFixtureJobs = [
  _fixtureJob('j-done-1', 'completed'),
  _fixtureJob('j-done-2', 'completed'),
  _fixtureJob('j-printing', 'printing'),
  _fixtureJob('j-queued', 'queued'),
  _fixtureJob('j-failed', 'failed'),
];

TolbaBridge _unbootstrappedBridge() => TolbaBridge();

Widget _dashboardHarness(TolbaBridge bridge, void Function(AppSection) setSection) {
  return MaterialApp(
    locale: const Locale('ar'),
    supportedLocales: AppLocalizations.supportedLocales,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    home: DashboardScreen(bridge: bridge, setSection: setSection),
  );
}

// Tall viewport so every ListView section (hero, stats, alerts, jobs) is
// built and visible — ListView only builds on-screen children.
void _tallViewport(WidgetTester tester) {
  tester.view.physicalSize = const Size(800, 2600);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);
}

void main() {
  group('computeDashboardStats (pure derivation from labeled fixture lists)', () {
    test('counts printers/jobs with the existing predicates', () {
      final stats = computeDashboardStats(_statsFixturePrinters, _statsFixtureJobs);
      expect(stats.totalPrinters, 3);
      expect(stats.onlineCount, 2);
      expect(stats.unavailableCount, 1);
      expect(stats.activeJobs, 2); // printing + queued (failed is terminal)
      expect(stats.completedJobs, 2);
      // No printer carries the V2 isDefault flag → honest fallback to the
      // first printer in live state.
      expect(stats.defaultPrinter?.id, 'p-online-1');
    });

    test('V2 isDefault flag wins over list order for the hero printer', () {
      final printers = [
        _fixturePrinter('p-first-not-default', 'ONLINE'),
        PrinterSummaryVm.fromMap({'id': 'p-flagged-default', 'onlineState': 'OFFLINE', 'isDefault': true}),
      ];
      final stats = computeDashboardStats(printers, const []);
      expect(stats.defaultPrinter?.id, 'p-flagged-default');
      expect(stats.defaultPrinter?.isDefault, isTrue);
    });

    test('empty live state yields zeros and no default printer', () {
      final stats = computeDashboardStats(const [], const []);
      expect(stats.totalPrinters, 0);
      expect(stats.onlineCount, 0);
      expect(stats.unavailableCount, 0);
      expect(stats.activeJobs, 0);
      expect(stats.completedJobs, 0);
      expect(stats.defaultPrinter, isNull);
    });
  });

  group('greetingIsMorning (pure)', () {
    test('morning before noon, evening from noon on', () {
      expect(greetingIsMorning(0), isTrue);
      expect(greetingIsMorning(9), isTrue);
      expect(greetingIsMorning(11), isTrue);
      expect(greetingIsMorning(12), isFalse);
      expect(greetingIsMorning(23), isFalse);
    });
  });

  group('DashboardScreen widget (un-bootstrapped bridge fixture — empty live state)', () {
    testWidgets('no printers: rich discovery CTA, honest alerts/jobs empty states',
        (tester) async {
      _tallViewport(tester);
      final sections = <AppSection>[];
      await tester.pumpWidget(_dashboardHarness(
        _unbootstrappedBridge(),
        sections.add,
      ));
      await tester.pumpAndSettle();

      // No default printer → discovery CTA hero.
      expect(find.text('لا توجد طابعات محفوظة بعد'), findsOneWidget);
      expect(find.text('اكتشف الطابعات'), findsOneWidget);
      // No jobs and no printer → jobs empty state WITHOUT a print CTA
      // (printing without a printer is not offered).
      expect(find.text('لا توجد مهام طباعة بعد'), findsOneWidget);
      expect(find.text('بدء الطباعة'), findsNothing);
      // Alerts empty state.
      expect(find.text('لا توجد تنبيهات حالية.'), findsOneWidget);
    });

    testWidgets('quick actions navigate to their four real sections', (tester) async {
      _tallViewport(tester);
      final sections = <AppSection>[];
      await tester.pumpWidget(_dashboardHarness(
        _unbootstrappedBridge(),
        sections.add,
      ));
      await tester.pumpAndSettle();

      await tester.tap(find.text('اكتشاف طابعة'));
      expect(sections, [AppSection.discovery]);

      await tester.tap(find.text('طباعة سريعة'));
      expect(sections, [AppSection.discovery, AppSection.printSource]);

      await tester.tap(find.text('الطابعات المحفوظة'));
      expect(sections, [AppSection.discovery, AppSection.printSource, AppSection.savedPrinters]);

      await tester.tap(find.text('التشخيص'));
      expect(sections, [AppSection.discovery, AppSection.printSource, AppSection.savedPrinters, AppSection.diagnostics]);
    });

    testWidgets('alerts empty state section opens the alerts section via view-all',
        (tester) async {
      _tallViewport(tester);
      final sections = <AppSection>[];
      await tester.pumpWidget(_dashboardHarness(
        _unbootstrappedBridge(),
        sections.add,
      ));
      await tester.pumpAndSettle();

      // The alerts section header's "view all" routes to the alerts section.
      await tester.tap(find.text('عرض الكل').first);
      expect(sections, [AppSection.alerts]);
    });
  });
}
