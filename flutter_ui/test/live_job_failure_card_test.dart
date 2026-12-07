import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Rows 50.45, 50.46, 50.48, 50.49: the failure card, mounted on the real screen and fed by the journal.
///
/// This is a screen test on purpose. Six widgets in this tree had a passing test of their own and nothing
/// mounting them, so a test that pumps the card proves the card and nothing else. Remove the mount from
/// LiveJobScreen and every test here fails: no card, no counts, no diagnostics link, no reroute action.
///
/// The counts must come from the journal's three buckets for THIS job's key, not from the job's progress
/// counter: the fixture's job reports 0 pages printed while the plan holds 3 confirmed, 2 unknown and 5
/// certainly not sent, so a mount that reads the wrong source shows different numbers and fails.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  Map<String, Object?> jobs = const <String, Object?>{};

  List<Map<String, Object?>> units(int count, String prefix) => [
        for (var i = 0; i < count; i++)
          {
            'copyIndex': 0,
            'pageIndex': i,
            'sequenceIndex': i,
            'side': 0,
            'stableKey': '$prefix-$i',
          },
      ];

  Map<String, Object?> failedJob({String submissionKey = 'key-1'}) => {
        'id': 'job-1',
        'traceId': 'trace-1',
        'submissionKey': submissionKey,
        'documentName': 'doc.pdf',
        'printerName': 'Printer One',
        'status': 'failed',
        'lifecycleState': 'FAILED',
        'protocolUsed': 'IPP',
        'createdAt': 0,
        'pageCount': 10,
        'pagesPrinted': 0,
        'progressPercent': -1,
        'message': 'PAPER_JAM',
        'explanation': '',
      };

  Map<String, Object?> planFor(String key) => {
        'ok': true,
        'plan': {
          'jobId': key,
          'originalPrinterId': 'prn-1',
          'targetPrinterId': 'prn-1',
          'targetPrinterName': 'Printer One',
          'toResend': units(5, 'resend'),
          'confirmed': units(3, 'confirmed'),
          'unknown': units(2, 'unknown'),
          'duplicateRisk': true,
          'needsUserApproval': true,
          'evidenceLevel': 'JOB',
          'reasons': <Object?>[],
        },
      };

  setUp(() {
    calls.clear();
    jobs = failedJob();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getJobs':
          return [jobs];
        case 'getPrinters':
          return [
            {'id': 'prn-1', 'displayName': 'Printer One'},
          ];
        case 'getDiscoveryState':
          return <String, Object?>{};
        case 'getRecoveryPlan':
          final args = call.arguments as Map<dynamic, dynamic>;
          return planFor(args['originalKey']?.toString() ?? '');
        case 'answerRecoveryPlan':
          return <String, Object?>{'ok': true};
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> pumpLiveJob(WidgetTester tester, List<AppSection> seen) async {
    // A tall surface, and a drag rather than a taller viewport: the live job screen is a ListView whose
    // children are built lazily, so on a short surface the failure block is never built at all and a
    // findsNothing would pass for the wrong reason.
    tester.view.physicalSize = const Size(1080, 3600);
    tester.view.devicePixelRatio = 3.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: bridge, setSection: seen.add)),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
    return bridge;
  }

  Future<void> scrollToCard(WidgetTester tester) async {
    await tester.scrollUntilVisible(find.byKey(const Key('failure-reroute-card')), 200,
        scrollable: find.byType(Scrollable).first);
    await tester.pump();
    // The card asks the host for this job's plan when it mounts, so give that future room to land before
    // anyone asserts on the counts: a card still waiting would show three "not known" lines.
    await tester.pump(const Duration(milliseconds: 100));
  }

  testWidgets('the failure card is mounted and shows the journal\'s three counts', (tester) async {
    final seen = <AppSection>[];
    final bridge = await pumpLiveJob(tester, seen);
    expect(bridge.jobs, isNotEmpty, reason: 'the mocked job list never reached the bridge');
    await scrollToCard(tester);
    expect(find.byKey(const Key('failure-reroute-card')), findsOneWidget);
    expect(find.text('3 page(s) confirmed printed'), findsOneWidget);
    expect(find.text('2 page(s) not confirmed, they may have printed'), findsOneWidget);
    expect(find.text('5 page(s) were never sent'), findsOneWidget);
    // The job reports 0 pages printed; a card fed from the progress counter instead of the journal
    // would print that 0 here, and this is the assertion that catches it.
    expect(find.text('0 page(s) confirmed printed'), findsNothing);
    // The recovery sheet owns the "also resend the unconfirmed pages" question, so this card does not
    // offer a checkbox whose answer it would drop on the floor.
    expect(find.byKey(const Key('failure-resend-unconfirmed')), findsNothing);
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('the diagnostics link is still reachable, from the card', (tester) async {
    final seen = <AppSection>[];
    final bridge = await pumpLiveJob(tester, seen);
    await scrollToCard(tester);
    final link = find.byKey(const Key('failure-diagnostics'));
    expect(link, findsOneWidget, reason: 'the card carries the diagnostics link');
    expect(find.text('Open full diagnostics'), findsOneWidget);
    await tester.ensureVisible(link);
    await tester.pump();
    await tester.tap(link);
    await tester.pumpAndSettle();
    expect(seen, <AppSection>[AppSection.diagnostics]);
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('the reroute action is still reachable, and opens this job\'s own plan', (tester) async {
    final seen = <AppSection>[];
    final bridge = await pumpLiveJob(tester, seen);
    await scrollToCard(tester);
    final door = find.byKey(const Key('failure-reroute-button'));
    expect(door, findsOneWidget, reason: 'the card carries the reroute action');
    // The clause's own words, not a shorter paraphrase of them.
    expect(find.text('Print the rest on another printer'), findsOneWidget);
    await tester.ensureVisible(door);
    await tester.pump();
    await tester.tap(door);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 50));
    // The first ask is the card's own count fetch, the second the sheet's; both carry the job's key.
    final asked = calls.where((c) => c.method == 'getRecoveryPlan').toList();
    expect(asked, isNotEmpty);
    for (final c in asked) {
      expect((c.arguments as Map<dynamic, dynamic>)['originalKey'], 'key-1');
    }
    expect(find.byKey(const Key('recovery-approve')), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('a job with no journal key gets the card, no reroute action, and no question to the host',
      (tester) async {
    jobs = failedJob(submissionKey: '');
    final seen = <AppSection>[];
    final bridge = await pumpLiveJob(tester, seen);
    expect(bridge.jobs, isNotEmpty, reason: 'the mocked job list never reached the bridge');
    await scrollToCard(tester);
    expect(find.byKey(const Key('failure-reroute-card')), findsOneWidget,
        reason: 'the counts and the diagnostics do not need a journal key');
    expect(find.byKey(const Key('failure-reroute-button')), findsNothing,
        reason: 'no key means there is no journal entry to open');
    expect(calls.where((c) => c.method == 'getRecoveryPlan'), isEmpty,
        reason: 'a plan asked for under a guessed key is worse than none');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });
}
