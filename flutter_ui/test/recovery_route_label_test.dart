import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/recovery_plan_screen.dart';

/// Row 50.45: the one button on the recovery surface, in the two forms the clause and the truth allow.
///
/// The clause names one button, «اطبع الباقي على طابعة أخرى». That sentence is only true when the plan
/// continues somewhere other than the printer the job started on, so the same button reads «اطبع الباقي»
/// when it does not, and when the host does not say where the job started. The choice of printer is the
/// list inside this sheet, not a second control.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  Map<String, Object?> plan = const {'ok': true, 'plan': <String, Object?>{}};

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

  Map<String, Object?> planMap({
    String? originalPrinterId = 'prn-1',
    String? targetPrinterId = 'prn-1',
  }) =>
      {
        'jobId': 'job-1',
        if (originalPrinterId != null) 'originalPrinterId': originalPrinterId,
        'targetPrinterId': targetPrinterId,
        'targetPrinterName': targetPrinterId == 'prn-1' ? 'Printer One' : 'Printer Two',
        'toResend': units(2, 'resend'),
        'confirmed': units(1, 'confirmed'),
        'unknown': units(1, 'unknown'),
        'duplicateRisk': true,
        'needsUserApproval': true,
        'evidenceLevel': 'JOB',
        'reasons': <Object?>[],
      };

  setUp(() {
    calls.clear();
    plan = {'ok': true, 'plan': planMap()};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getPrinters':
          return [
            {'id': 'prn-1', 'displayName': 'Printer One'},
            {'id': 'prn-2', 'displayName': 'Printer Two'},
          ];
        case 'getJobs':
          return <Object?>[];
        case 'getDiscoveryState':
          return <String, Object?>{};
        case 'getRecoveryPlan':
          final args = call.arguments as Map<dynamic, dynamic>;
          final preferred = args['preferredTargetPrinterId'] as String?;
          if (preferred == null) return plan;
          return {'ok': true, 'plan': planMap(targetPrinterId: preferred)};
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

  Future<void> openSheet(WidgetTester tester, TolbaBridge bridge) async {
    // A tall surface: these sheets and the live job screen are scroll views whose
    // children are built lazily, so on the default 800x600 the control under test is
    // never built at all - ensureVisible cannot scroll to a widget that does not exist.
    tester.view.physicalSize = const Size(1080, 3600);
    tester.view.devicePixelRatio = 3.0;
    addTearDown(tester.view.reset);
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => Center(
            child: ElevatedButton(
              key: const Key('host-open'),
              onPressed: () => showRecoveryPlanSheet(
                context,
                bridge: bridge,
                submissionKey: 'key-1',
              ),
              child: const Text('open'),
            ),
          ),
        ),
      ),
    ));
    await tester.tap(find.byKey(const Key('host-open')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
  }

  testWidgets('continuing where it started reads "Print the rest"', (tester) async {
    await openSheet(tester, TolbaBridge());
    expect(find.text('Print the rest'), findsOneWidget);
    expect(find.text('Print the rest on another printer'), findsNothing);
    // The choice is on this sheet, so the list is here without pressing anything.
    expect(find.byKey(const Key('recovery-pick-title')), findsOneWidget);
  });

  testWidgets('continuing elsewhere uses the clause words', (tester) async {
    plan = {'ok': true, 'plan': planMap(targetPrinterId: 'prn-2')};
    await openSheet(tester, TolbaBridge());
    expect(find.text('Print the rest on another printer'), findsOneWidget);
    expect(find.text('Print the rest'), findsNothing);
  });

  testWidgets('an original the host did not name is not claimed as another printer', (tester) async {
    plan = {'ok': true, 'plan': planMap(originalPrinterId: null, targetPrinterId: 'prn-2')};
    await openSheet(tester, TolbaBridge());
    expect(find.text('Print the rest'), findsOneWidget);
    expect(find.text('Print the rest on another printer'), findsNothing);
  });

  testWidgets('a pick rebuilds the plan for that printer and the button sends it', (tester) async {
    // Open on a plan that continues on prn-1. The picker offers where else the job could continue, so prn-2 is only
    // offered when the plan does not already target it - the setup has to match the rule the test is testing.
    plan = {'ok': true, 'plan': planMap(targetPrinterId: 'prn-1')};
    await openSheet(tester, TolbaBridge());
    // The picker sits inside the sheet's scroll view; on a short test surface it is below the fold, and a tap
    // there lands on the sheet background instead of the row. Scroll it into view, then tap what is on screen.
    await tester.ensureVisible(find.byKey(const Key('recovery-pick-prn-2')));
    await tester.pump();
    // The picker is disabled while the sheet is busy (recovery_plan_screen.dart:382
    // enabled: !_busy), so a tap before it settles is a no-op and the plan is never
    // rebuilt. Let the sheet finish first.
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump();
    // Diagnostic: if the InkWell has no onTap the sheet is still busy and the tap below cannot do anything.
    // This asserts the harness state, so a failure here names the sheet, not the product.
    final picker = tester.widget<InkWell>(find.byKey(const Key('recovery-pick-prn-2')));
    expect(picker.onTap, isNotNull,
        reason: 'the picker was still disabled when the test tapped it');
    final planCallsBefore = calls.where((c) => c.method == 'getRecoveryPlan').length;
    await tester.tap(find.byKey(const Key('recovery-pick-prn-2')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
    // Count the call the pick makes, rather than taking the last one in the list: lastWhere was reading whichever
    // getRecoveryPlan happened to come last, which is not the same thing as the one this tap caused.
    final planCalls = calls.where((c) => c.method == 'getRecoveryPlan').toList();
    final caused = planCalls.skip(planCallsBefore).toList();
    final targets = caused
        .map((c) => (c.arguments as Map<dynamic, dynamic>)['preferredTargetPrinterId'])
        .toList();
    // The tap must cause a plan fetch that names the printer the user picked. It may cause more than one - the
    // sheet refetches on rebuild - so this asserts the call that carries the pick, not an exact call count.
    expect(targets, contains('prn-2'),
        reason: 'the pick must rebuild the plan for prn-2; the calls the tap caused asked for $targets');
    final asked = caused.firstWhere(
        (c) => (c.arguments as Map<dynamic, dynamic>)['preferredTargetPrinterId'] == 'prn-2');

    await tester.tap(find.byKey(const Key('recovery-approve')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
    final answer = calls.lastWhere((c) => c.method == 'answerRecoveryPlan');
    expect((answer.arguments as Map<dynamic, dynamic>)['expectedTargetPrinterId'], 'prn-2');
    expect((answer.arguments as Map<dynamic, dynamic>)['approved'], true);
  });
}
