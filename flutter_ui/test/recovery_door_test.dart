import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// Row 50.45: the one button the clause names, on the failure card, opening the recovery sheet for THIS job.
///
/// This is the reach proof, not a render check: remove the button from the failure block and this test fails,
/// because nothing then carries the key the job recorded to getRecoveryPlan. The key it must pass is the job's
/// own - a job matched to a journal entry by printer and time is a guess, and a guess here spends paper.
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
        'pageCount': 4,
        'progressPercent': -1,
        'message': 'انقطع الإرسال',
        'explanation': 'The connection dropped while sending.',
      };

  Map<String, Object?> planFor(String key) => {
        'ok': true,
        'plan': {
          'jobId': key,
          'originalPrinterId': 'prn-1',
          'targetPrinterId': 'prn-1',
          'targetPrinterName': 'Printer One',
          'toResend': units(2, 'resend'),
          'confirmed': units(1, 'confirmed'),
          'unknown': units(1, 'unknown'),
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

  Future<TolbaBridge> pumpLiveJob(WidgetTester tester) async {
    // A tall surface: these sheets and the live job screen are scroll views whose
    // children are built lazily, so on the default 800x600 the control under test is
    // never built at all - ensureVisible cannot scroll to a widget that does not exist.
    tester.view.physicalSize = const Size(1080, 3600);
    tester.view.devicePixelRatio = 3.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: LiveJobScreen(bridge: bridge),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
    return bridge;
  }

  testWidgets('a failed job with a key shows the button and it opens that job\'s plan', (tester) async {
    final bridge = await pumpLiveJob(tester);
    // Diagnostic: the screen falls back to an idle placeholder when no job reaches it, and then the negative
    // test below passes for the wrong reason. Assert the fixture actually arrived before asserting on widgets.
    expect(bridge.jobs, isNotEmpty, reason: 'the mocked job list never reached the bridge');
    final door = find.byKey(const Key('failure-reroute-button'));
    // The live job screen is a ListView, so the failure block is built only when it comes into view. Drag it in
    // rather than raise the viewport: a viewport tall enough to build it says nothing about a real phone.
    // scrollUntilVisible throws if it never appears, so a missing block still fails here, for its own reason.
    await tester.scrollUntilVisible(door, 200, scrollable: find.byType(Scrollable).first);
    await tester.pump();
    expect(door, findsOneWidget, reason: 'the failure card must carry the recovery button');
    // The clause's own words on the door, not a shorter paraphrase of them.
    expect(find.text('Print the rest on another printer'), findsOneWidget);

    // The failure block can sit below the fold on a short test surface; scroll it in before tapping so the tap
    // lands on the button rather than on whatever is behind it.
    await tester.ensureVisible(door);
    await tester.pump();
    await tester.tap(door);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump(const Duration(milliseconds: 50));

    // Two asks can be here: the card's own count fetch when it mounted, and the sheet's. Both carry the
    // job's key, so the key assertion below holds for either, and the sheet's own key proves the tap
    // opened it.
    final asked = calls.where((c) => c.method == 'getRecoveryPlan').toList();
    expect(asked, isNotEmpty, reason: 'the card asks for the plan, and the sheet asks again');
    // The key the job carried, not one derived from printer and time.
    expect((asked.first.arguments as Map<dynamic, dynamic>)['originalKey'], 'key-1');
    expect(find.byKey(const Key('recovery-approve')), findsOneWidget);
  });

  testWidgets('a failed job that recorded no key is not offered a recovery surface', (tester) async {
    jobs = failedJob(submissionKey: '');
    final bridge = await pumpLiveJob(tester);
    expect(bridge.jobs, isNotEmpty, reason: 'the mocked job list never reached the bridge');
    // The card itself is still there - the counts and the diagnostics do not need a journal key - so this
    // negative is a real absence and not a block that was never built. Drag it in first for that reason.
    await tester.scrollUntilVisible(find.byKey(const Key('failure-reroute-card')), 200,
        scrollable: find.byType(Scrollable).first);
    await tester.pump();
    expect(find.byKey(const Key('failure-reroute-card')), findsOneWidget);
    expect(find.byKey(const Key('failure-reroute-button')), findsNothing,
        reason: 'no key means there is no journal entry to open');
    expect(calls.where((c) => c.method == 'getRecoveryPlan'), isEmpty,
        reason: 'a plan asked for under a guessed key is worse than none');
  });
}
