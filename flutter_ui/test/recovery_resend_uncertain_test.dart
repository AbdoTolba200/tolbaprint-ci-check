import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/recovery_plan_screen.dart';

/// Row 50.45: the resend of unconfirmed pages is reachable only from this sheet, only when there is an unconfirmed
/// unit, never as the default action, and it sends nothing until a second, explicit question is answered.
///
/// Each of those fails by name here: drop the guard and the absence test fails, drop the question and the
/// nothing-is-sent test fails, and drop the target the user was shown and the last test fails.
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

  Map<String, Object?> planMap({int unknown = 1}) => {
        'jobId': 'key-1',
        'originalPrinterId': 'prn-1',
        'targetPrinterId': 'prn-2',
        'targetPrinterName': 'Printer Two',
        'toResend': units(2, 'resend'),
        'confirmed': units(1, 'confirmed'),
        'unknown': units(unknown, 'unknown'),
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
          return plan;
        case 'resendUncertainUnits':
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

  Future<void> openSheet(WidgetTester tester) async {
    // A tall surface: these sheets and the live job screen are scroll views whose
    // children are built lazily, so on the default 800x600 the control under test is
    // never built at all - ensureVisible cannot scroll to a widget that does not exist.
    tester.view.physicalSize = const Size(1080, 3600);
    tester.view.devicePixelRatio = 3.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => Center(
            child: ElevatedButton(
              key: const Key('host-open'),
              onPressed: () => showRecoveryPlanSheet(context, bridge: bridge, submissionKey: 'key-1'),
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

  testWidgets('a plan with no unconfirmed unit offers no resend control', (tester) async {
    plan = {'ok': true, 'plan': planMap(unknown: 0)};
    await openSheet(tester);
    expect(find.byKey(const Key('recovery-resend-uncertain')), findsNothing);
  });

  testWidgets('the control asks a second question naming duplication and sends nothing by being pressed',
      (tester) async {
    await openSheet(tester);
    final control = find.byKey(const Key('recovery-resend-uncertain'));
    expect(control, findsOneWidget);
    // The control is inside the sheet's scroll view and below the fold on a short test surface.
    await tester.ensureVisible(control);
    await tester.pump();
    await tester.tap(control);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    // The words name duplication; a generic "are you sure" would fail here.
    expect(find.textContaining('second copy of the same page'), findsOneWidget);
    expect(find.textContaining('never sent again'), findsOneWidget);
    // Pressing the control sent nothing: the question comes first.
    expect(calls.where((c) => c.method == 'resendUncertainUnits'), isEmpty);

    // Cancelling sends nothing either.
    await tester.tap(find.text('Cancel - send nothing'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(calls.where((c) => c.method == 'resendUncertainUnits'), isEmpty);
  });

  testWidgets('answering the second question sends with the target the user was shown', (tester) async {
    await openSheet(tester);
    await tester.ensureVisible(find.byKey(const Key('recovery-resend-uncertain')));
    await tester.pump();
    await tester.tap(find.byKey(const Key('recovery-resend-uncertain')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    // The sheet gates its controls on busy, so let it settle before the answer tap.
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump();
    await tester.tap(find.text('Resend them now'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    final sent = calls.where((c) => c.method == 'resendUncertainUnits').toList();
    expect(sent, hasLength(1));
    final args = sent.first.arguments as Map<dynamic, dynamic>;
    expect(args['originalKey'], 'key-1');
    expect(args['explicit'], true);
    expect(args['expectedTargetPrinterId'], 'prn-2');
  });
}
