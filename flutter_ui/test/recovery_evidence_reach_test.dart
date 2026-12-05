import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/recovery_entry.dart';

/// 34.14 reach: the evidence sources and gaps the planner carries are shown on the recovery sheet the user opens.
/// The host is mocked at the platform channel, so the real TolbaBridge parse and the real sheet are what is asserted.
/// If the sheet stopped reading evidenceSources or evidenceGaps, or the bridge stopped parsing them, these fail.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  Map<String, Object?> plan = const {};

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getInterruptedSends':
          return {
            'ok': true,
            'items': [
              {
                'submissionKey': 'key-1',
                'printerId': 'prn-1',
                'updatedAtMs': 1700000000000,
                'detail': 'cut',
                'confirmedUnits': 1,
                'uncertainUnits': 0,
                'remainingUnits': 2,
              }
            ],
          };
        case 'getRecoveryPlan':
          return plan;
        default:
          return null;
      }
    });
  });

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Map<String, Object?> planMap({Object? sources}) => {
        'jobId': 'job-1',
        'targetPrinterId': 'prn-1',
        'targetPrinterName': 'HP LaserJet 9',
        'toResend': [
          {'copyIndex': 0, 'pageIndex': 0, 'sequenceIndex': 0, 'side': 0, 'stableKey': 'r-0'}
        ],
        'confirmed': <Object?>[],
        'unknown': <Object?>[],
        'duplicateRisk': false,
        'needsUserApproval': true,
        'evidenceLevel': 'JOB',
        if (sources != null) 'evidenceSources': sources,
      };

  Future<void> open(WidgetTester tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: RecoveryEntryCard(bridge: TolbaBridge()))),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 10));
    await tester.tap(find.byKey(const Key('recovery-open-key-1')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 50));
    expect(find.text('Recovery plan'), findsOneWidget, reason: 'fixture: the sheet must have opened');
  }

  testWidgets('the sheet names where the plan\'s evidence came from and what could not be read', (tester) async {
    plan = {
      'ok': true,
      'plan': planMap(sources: ['journal', 'printer']),
      'evidenceGaps': ['The printer sent no page count.'],
    };
    await open(tester);
    expect(
      tester.widget<Text>(find.byKey(const Key('recovery-evidence-sources'))).data,
      "Evidence read from: the job's record, the printer's own report",
    );
    expect(find.text('What the record could not read:'), findsOneWidget);
    expect(find.text('• The printer sent no page count.'), findsOneWidget);
  });

  testWidgets('a plan whose host named no source and no gap says nothing about either', (tester) async {
    plan = {'ok': true, 'plan': planMap(), 'evidenceGaps': <Object?>[]};
    await open(tester);
    expect(find.byKey(const Key('recovery-evidence-sources')), findsNothing);
    expect(find.byKey(const Key('recovery-evidence-gap')), findsNothing);
  });

  testWidgets('a source name the screen does not know is shown as the host sent it', (tester) async {
    plan = {'ok': true, 'plan': planMap(sources: ['spooler']), 'evidenceGaps': <Object?>[]};
    await open(tester);
    expect(tester.widget<Text>(find.byKey(const Key('recovery-evidence-sources'))).data, 'Evidence read from: spooler');
  });
}
