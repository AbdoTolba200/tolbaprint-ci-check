import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/recovery_plan.dart';

/// Spec 34 / 34.25: the plan reaches Dart with the fields the surface shows, a job with no plan is
/// not an empty plan, and the answer carries the printer the screen displayed so a moved plan is
/// refused instead of acted on.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> unit(int copy, int page, int seq) => {
        'copyIndex': copy,
        'pageIndex': page,
        'sequenceIndex': seq,
        'side': 0,
        'stableKey': 'job-1:$copy:$page:0',
      };

  Map<String, dynamic> planPayload({
    String? targetPrinterId = 'printer-2',
    int resend = 2,
    int unknown = 1,
    String evidenceLevel = 'JOB',
    bool evidenceStale = false,
  }) =>
      {
        'jobId': 'job-1',
        'targetPrinterId': targetPrinterId,
        'targetPrinterName': 'Office LaserJet',
        'toResend': [for (var i = 0; i < resend; i++) unit(0, i, i)],
        'confirmed': [unit(0, 0, 0)],
        'unknown': [for (var i = 0; i < unknown; i++) unit(1, i, 10 + i)],
        'copiesCompleted': 0,
        'copiesUntouched': [1],
        'duplicateRisk': unknown > 0,
        'needsUserApproval': true,
        'autoContinueAllowed': false,
        'orderPreserved': true,
        'evidenceLevel': evidenceLevel,
        'evidenceStale': evidenceStale,
        'mismatches': [
          {'setting': 'duplex', 'original': 'two-sided', 'replacement': 'one-sided', 'material': true},
        ],
        'reasons': [
          {'code': 'UNKNOWN_UNITS', 'textAr': 'وحدة قد تكون خرجت ولم تتأكد.', 'source': null},
        ],
        'audit': ['job=job-1 original=printer-1 target=printer-2'],
        'idempotencyKeys': ['job-1:0:0:0'],
      };

  test('row34 a plan reaches Dart with its units, flags and reasons', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'getRecoveryPlan');
      expect(call.arguments['originalKey'], 'job-1');
      return {'ok': true, 'plan': planPayload(), 'evidenceGaps': <String>[]};
    });

    final outcome = await bridge.getRecoveryPlan('job-1');
    expect(outcome, isNotNull);
    expect(outcome!.ok, isTrue);
    final plan = outcome.plan!;
    expect(plan.jobId, 'job-1');
    expect(plan.targetPrinterId, 'printer-2');
    expect(plan.toResend.length, 2);
    expect(plan.unknown.length, 1);
    expect(plan.duplicateRisk, isTrue);
    expect(plan.mismatches.single.material, isTrue);
    expect(plan.reasons.single.textAr, contains('قد تكون خرجت'));
    expect(plan.evidenceLevel, 'JOB');
    expect(plan.pageLevelEvidenceMissing, isTrue);
    expect(plan.toResend.first.stableKey, 'job-1:0:0:0');
  });

  test('row34 a job with no plan is not an empty plan', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      return {
        'ok': false,
        'error': 'NO_RECOVERY_PLAN',
        'evidenceGaps': ['The job is not in the journal.'],
      };
    });

    final outcome = await bridge.getRecoveryPlan('job-1');
    expect(outcome, isNotNull);
    expect(outcome!.ok, isFalse);
    expect(outcome.plan, isNull);
    expect(outcome.error, 'NO_RECOVERY_PLAN');
    expect(outcome.evidenceGaps.single, contains('journal'));
  });

  test('row34 an unreachable host is null, not an empty plan', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);

    expect(await bridge.getRecoveryPlan('job-1'), isNull);
  });

  test('row34_25 the answer carries the plan key, the decision and the printer the screen showed',
      () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    Map<dynamic, dynamic>? seen;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'answerRecoveryPlan');
      seen = call.arguments as Map<dynamic, dynamic>;
      return {'ok': true};
    });

    final outcome = await bridge.answerRecoveryPlan(
      originalKey: 'job-1',
      approved: true,
      expectedTargetPrinterId: 'printer-2',
    );
    expect(outcome.ok, isTrue);
    expect(seen!['originalKey'], 'job-1');
    expect(seen!['approved'], isTrue);
    expect(seen!['expectedTargetPrinterId'], 'printer-2');
  });

  test('row34_25 a decline is sent as a decision, not as a missing answer', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    Map<dynamic, dynamic>? seen;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      seen = call.arguments as Map<dynamic, dynamic>;
      return {'ok': true};
    });

    await bridge.answerRecoveryPlan(
      originalKey: 'job-1',
      approved: false,
      expectedTargetPrinterId: 'printer-2',
    );
    expect(seen!['approved'], isFalse);
  });

  test('row34_25 no expected printer is sent when the plan named the original', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    Map<dynamic, dynamic>? seen;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      seen = call.arguments as Map<dynamic, dynamic>;
      return {'ok': true};
    });

    await bridge.answerRecoveryPlan(originalKey: 'job-1', approved: true);
    expect(seen!.containsKey('expectedTargetPrinterId'), isFalse);
  });

  test('row34_25 a moved plan keeps its refusal code so the screen can re-read the plan', () async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      return {
        'ok': false,
        'code': 'PLAN_CHANGED',
        'message': 'The plan now points to a different printer than the one you were shown.',
      };
    });

    final outcome = await bridge.answerRecoveryPlan(
      originalKey: 'job-1',
      approved: true,
      expectedTargetPrinterId: 'printer-2',
    );
    expect(outcome.ok, isFalse);
    expect(outcome.code, 'PLAN_CHANGED');
    expect(outcome.message, contains('different printer'));
  });

  test('row34 the lead sentence names what may already be on paper before offering anything', () {
    final plan = RecoveryPlanVm.fromMap(planPayload());
    expect(plan.leadText(arabic: true), contains('قد تكون خرجت'));
    expect(plan.leadText(arabic: false).toLowerCase(), contains('may already have printed'));
  });

  test('row34 continuing needs both a printer and a unit that is safe to send', () {
    final withBoth = RecoveryPlanVm.fromMap(planPayload());
    expect(withBoth.canContinue, isTrue);

    final nothingSafe = RecoveryPlanVm.fromMap(planPayload(resend: 0));
    expect(nothingSafe.canContinue, isFalse);
    // 34.4: "if a page is Unknown, do not resend it automatically; show the user the possibility of a
    // duplicate copy if they choose to reprint it." With an uncertain unit in the plan the lead has to
    // be that possibility, not a claim that nothing is safe - so this asserts the duplicate sentence.
    final lead = nothingSafe.leadText(arabic: false).toLowerCase();
    expect(lead, contains('may already have printed'));
    expect(lead, contains('will not be resent unless you choose'));

    // The third branch is not dead: with no uncertain unit and nothing safe to send, that is the lead.
    final noUnitsAtAll = RecoveryPlanVm.fromMap(planPayload(resend: 0, unknown: 0));
    expect(noUnitsAtAll.canContinue, isFalse);
    expect(
      noUnitsAtAll.leadText(arabic: false).toLowerCase(),
      contains('nothing is safe to resend'),
    );

    final noTarget = RecoveryPlanVm.fromMap(planPayload(targetPrinterId: null));
    expect(noTarget.canContinue, isFalse);
    expect(noTarget.hasTarget, isFalse);
  });

  test('row34 page-level evidence is reported as missing unless the printer said PAGE', () {
    expect(RecoveryPlanVm.fromMap(planPayload(evidenceLevel: 'PAGE')).pageLevelEvidenceMissing, isFalse);
    expect(RecoveryPlanVm.fromMap(planPayload(evidenceLevel: 'JOB')).pageLevelEvidenceMissing, isTrue);
    expect(RecoveryPlanVm.fromMap(planPayload(evidenceLevel: 'NONE')).pageLevelEvidenceMissing, isTrue);
  });
}
