import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_result_presentation.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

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

  // ---------------------------------------------------------------------------
  // An unconfirmed job ('unknown') is finished: the app's own model says so
  // (models/job_result_presentation.dart) and the history screen already draws
  // it that way. The dashboard used to say three things about one such job: the
  // stat strip counted it as active, both lists left it out, and the user read
  // "no job is running" and "no job has ever run" under a count of one.
  // ---------------------------------------------------------------------------
  group('an unconfirmed job is finished everywhere on the dashboard', () {
    test('active and recent split every status, and nothing falls through', () {
      const statuses = [
        'queued',
        'submitted',
        'spooling',
        'processing',
        'printing',
        'completed',
        'success',
        'failed',
        'cancelled',
        'canceled',
        'unknown',
        'pending',
        'paused',
      ];
      for (final status in statuses) {
        // Exactly one of the two lists, never both and never neither: that is what stops a job
        // from being counted as running and being invisible at the same time.
        expect(jobStatusIsActive(status) != jobStatusIsRecent(status), isTrue,
            reason: '$status must land in exactly one list');
      }
      expect(jobStatusIsActive('unknown'), isFalse);
      expect(jobStatusIsRecent('unknown'), isTrue);
      // The states the printer reports as work in progress stay active.
      for (final status in ['queued', 'submitted', 'spooling', 'processing', 'printing']) {
        expect(jobStatusIsActive(status), isTrue, reason: status);
      }
    });

    test('the stat strip does not count an unconfirmed job as active', () {
      final stats = computeDashboardStats(const [], [
        _fixtureJob('j-unknown', 'unknown'),
        _fixtureJob('j-done', 'completed'),
      ]);
      expect(stats.activeJobs, 0);
      expect(stats.completedJobs, 1);
    });

    testWidgets('the job has a line, the recent list is not empty, nothing claims it is running',
        (tester) async {
      _tallViewport(tester);
      const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return <String, dynamic>{
            'printers': <Map<String, dynamic>>[],
            'jobs': <Map<String, dynamic>>[
              {
                'id': 'j-unknown',
                'documentName': 'تقرير الصيانة.pdf',
                'printerName': 'LaserJet',
                'status': 'unknown',
                'totalPages': 3,
              },
            ],
            'settings': <String, dynamic>{},
          };
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));

      final bridge = TolbaBridge();
      await bridge.bootstrap();
      await tester.pumpWidget(_dashboardHarness(bridge, (_) {}));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));

      // The job is on the screen, once, with the app's own words for an unconfirmed result.
      expect(find.text('تقرير الصيانة.pdf'), findsOneWidget);
      expect(find.text('النتيجة غير مؤكدة'), findsOneWidget);
      // The recent list is not empty...
      expect(find.text('لا توجد مهام طباعة بعد'), findsNothing);
      // ...and the active section is right that nothing is running.
      expect(find.text('لا توجد مهام قيد التنفيذ'), findsOneWidget);
      // The strip agrees with both: the active tile reads zero, not one.
      final tile = find.byKey(const ValueKey('dash-stat-active-jobs'));
      expect(tile, findsOneWidget);
      final count = tester.widget<CountUpText>(
          find.descendant(of: tile, matching: find.byType(CountUpText)));
      expect(count.value, 0);

      bridge.dispose();
    });
  });
}
