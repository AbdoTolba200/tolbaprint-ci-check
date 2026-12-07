import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';

/// The dashboard must give one answer about one job.
///
/// The stat strip and the two job lists all read the same bridge.jobs, but through their own
/// predicates: the strip counted 'completed' by literal while the recent list counted through
/// jobStatusIsRecent, whose terminal set includes 'success'. So a job could be drawn as a
/// finished card and left out of the finished count, on the same screen, both labelled
/// "completed". This file holds the invariant rather than the incident: whatever statuses arrive,
/// every job is drawn once, and the tile above a list is the number of jobs that list holds.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  TolbaBridge? activeBridge;
  void disposeActiveBridge() {
    activeBridge?.dispose();
    activeBridge = null;
  }

  Map<String, dynamic> job(String id, String status) => <String, dynamic>{
        'id': id,
        'documentName': '$id.pdf',
        'printerName': 'LaserJet',
        'status': status,
        'totalPages': 1,
      };

  Future<void> pumpDashboard(WidgetTester tester, List<Map<String, dynamic>> jobs) async {
    tester.view.physicalSize = const Size(900, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[
            {'id': 'p1', 'name': 'LaserJet', 'online': true},
          ],
          'jobs': jobs,
          'settings': <String, dynamic>{},
        };
      }
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(_channel, null));
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    activeBridge = bridge;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: DashboardScreen(bridge: bridge, setSection: (AppSection _) {}),
    ));
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
  }

  Finder cardsOf(String runtimeName) =>
      find.byWidgetPredicate((w) => w.runtimeType.toString() == runtimeName);

  int drawnActive() => cardsOf('_ActiveJobCard').evaluate().length;
  int drawnRecent() => cardsOf('_RecentJobCard').evaluate().length;

  /// The number a stat tile shows. Read from the tile itself, not from the count behind it: what the
  /// user reads is the thing this test is about.
  Future<int> tileValue(WidgetTester tester, String label) async {
    final tile = find.ancestor(
      of: find.text(label),
      matching: find.byWidgetPredicate((w) => w.runtimeType.toString() == '_StatTile'),
    );
    expect(tile, findsOneWidget, reason: 'the dashboard draws no "$label" tile');
    final texts = find.descendant(of: tile, matching: find.byType(Text)).evaluate();
    for (final element in texts) {
      final data = (element.widget as Text).data;
      final value = data == null ? null : int.tryParse(data.trim());
      if (value != null) return value;
    }
    fail('the "$label" tile shows no number');
  }

  // Every status the app knows, plus one it has never been taught. The last is the case the shared
  // rule was written for: a job the app cannot describe must not disappear from both lists.
  const statuses = <String>[
    'queued',
    'printing',
    'paused',
    'completed',
    'success',
    'failed',
    'cancelled',
    'unknown',
    'teleporting',
  ];

  testWidgets('every status is drawn exactly once, in one list or the other', (tester) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    for (final status in statuses) {
      await pumpDashboard(tester, <Map<String, dynamic>>[job('j-$status', status)]);
      final drawn = drawnActive() + drawnRecent();
      expect(drawn, 1,
          reason: 'status "$status" is drawn $drawn times: it is in both lists or in neither');
      final active = await tileValue(tester, l10n.dashStatActiveJobs);
      final completed = await tileValue(tester, l10n.dashStatCompleted);
      expect(active, drawnActive(),
          reason: 'status "$status": the active tile says $active, the active list draws ${drawnActive()}');
      // The completed tile is not the recent list: the list draws every finished job with its own
      // label, and the tile holds only the ones the printer said it finished.
      final expectedCompleted = (status == 'completed' || status == 'success') ? 1 : 0;
      expect(completed, expectedCompleted,
          reason: 'status "$status" is counted $completed times as completed');
      disposeActiveBridge();
    }
  });

  testWidgets('a status the app was never taught is active, not finished', (tester) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await pumpDashboard(tester, <Map<String, dynamic>>[job('j-odd', 'teleporting')]);
    expect(await tileValue(tester, l10n.dashStatActiveJobs), 1);
    expect(await tileValue(tester, l10n.dashStatCompleted), 0);
    expect(drawnActive(), 1);
    expect(drawnRecent(), 0);
    disposeActiveBridge();
  });

  testWidgets("a 'success' job is counted as completed, a failed one is not", (tester) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await pumpDashboard(tester, <Map<String, dynamic>>[
      job('j-a', 'completed'),
      job('j-b', 'success'),
      job('j-c', 'printing'),
    ]);
    expect(await tileValue(tester, l10n.dashStatActiveJobs), 1);
    expect(await tileValue(tester, l10n.dashStatCompleted), 2,
        reason: "a job whose status is 'success' is completed, so it is counted beside 'completed'");
    expect(drawnRecent(), 2);
    disposeActiveBridge();
  });

  testWidgets('finished without succeeding is recent but never completed', (tester) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await pumpDashboard(tester, <Map<String, dynamic>>[
      job('j-f', 'failed'),
      job('j-c', 'cancelled'),
      job('j-u', 'unknown'),
    ]);
    expect(drawnRecent(), 3);
    expect(await tileValue(tester, l10n.dashStatCompleted), 0,
        reason: 'a count labelled completed held failed, cancelled and unconfirmed jobs');
    expect(await tileValue(tester, l10n.dashStatActiveJobs), 0);
    disposeActiveBridge();
  });

  testWidgets('past the three-card preview the tile still reports the real total', (tester) async {
    final l10n = await AppLocalizations.delegate.load(const Locale('en'));
    await pumpDashboard(tester, <Map<String, dynamic>>[
      for (var i = 0; i < 5; i++) job('j-$i', 'printing'),
    ]);
    // The list is a preview and says so; the tile is a count and must not inherit the cap.
    expect(drawnActive(), 3);
    expect(await tileValue(tester, l10n.dashStatActiveJobs), 5);
    expect(await tileValue(tester, l10n.dashStatCompleted), 0);
    disposeActiveBridge();
  });
}
