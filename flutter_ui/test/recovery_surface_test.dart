import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/recovery_entry.dart';

/// Spec 34 / 34.25: what the recovery surface renders, and nothing broader than that.
///
/// Four claims, one group each: the sheet shows the plan it was handed rather than a plan of its own,
/// duplicate risk is shown as duplicate risk, a job with no plan gets a reason and no button, and the
/// entry point exists only when `getInterruptedSends` reported something - that list being the only
/// key source there is.
///
/// The host is mocked at the platform channel, the same way bridge_v2_test.dart does it: the bridge
/// under test is the real TolbaBridge, so what is asserted is the real parse, the real widget and the
/// real answer the screen sends back.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  Map<String, Object?> sends = const {'ok': true, 'items': <Object?>[]};
  Map<String, Object?> plan = const {'ok': true, 'plan': <String, Object?>{}};
  Map<String, Object?> answer = const {'ok': true};

  setUp(() {
    calls.clear();
    sends = const {'ok': true, 'items': <Object?>[]};
    plan = const {'ok': true, 'plan': <String, Object?>{}};
    answer = const {'ok': true};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'getInterruptedSends':
          return sends;
        case 'getRecoveryPlan':
          return plan;
        case 'answerRecoveryPlan':
          return answer;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, Object?> send({
    String key = 'key-1',
    String printerId = 'prn-1',
    String detail = 'انقطع الإرسال',
  }) =>
      {
        'submissionKey': key,
        'printerId': printerId,
        'updatedAtMs': 1700000000000,
        'detail': detail,
        'confirmedUnits': 1,
        'uncertainUnits': 2,
        'remainingUnits': 3,
      };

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
    String? targetPrinterId = 'prn-1',
    String? targetPrinterName = 'HP LaserJet 9',
    int toResend = 3,
    int confirmed = 1,
    int unknown = 2,
    bool duplicateRisk = false,
    String evidenceLevel = 'JOB',
  }) =>
      {
        'jobId': 'job-1',
        'targetPrinterId': targetPrinterId,
        'targetPrinterName': targetPrinterName,
        'toResend': units(toResend, 'resend'),
        'confirmed': units(confirmed, 'confirmed'),
        'unknown': units(unknown, 'unknown'),
        'duplicateRisk': duplicateRisk,
        'needsUserApproval': true,
        'evidenceLevel': evidenceLevel,
        'reasons': [
          {'code': 'JOB_STATE', 'textAr': 'الطابعة لم تبلّغ عن تقدم'},
        ],
      };

  Future<void> pumpEntry(WidgetTester tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: RecoveryEntryCard(bridge: TolbaBridge()),
        ),
      ),
    ));
    await tester.pump(); // resolve getInterruptedSends
    await tester.pump(const Duration(milliseconds: 10));
  }

  Future<void> openSheet(WidgetTester tester, {String key = 'key-1'}) async {
    await tester.tap(find.byKey(Key('recovery-open-$key')));
    await tester.pump(); // push the sheet route
    await tester.pump(const Duration(milliseconds: 400)); // sheet animation
    await tester.pump(); // resolve getRecoveryPlan
    await tester.pump(const Duration(milliseconds: 50));
  }

  group('the sheet renders the plan it was given', () {
    testWidgets('every figure on the screen comes from the plan', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {'ok': true, 'plan': planMap()};
      await pumpEntry(tester);
      await openSheet(tester);

      expect(find.text('Recovery plan'), findsOneWidget);
      expect(find.text('Continues on: HP LaserJet 9'), findsOneWidget);
      // The counts are the lengths of the arrays the host sent, not a guess about the job.
      expect(
        find.text('Confirmed: 1 · may have printed: 2 · safe to send: 3'),
        findsOneWidget,
      );
      expect(
        find.text('Print the rest'),
        findsOneWidget,
      );
      // The sheet is English (this MaterialApp sets no locale), so the reason is the English
      // sentence for the engine's code. It used to print the host's Arabic verbatim, which is the
      // defect the review-findings test in zz_review_findings_test.dart pins on this same surface;
      // the Arabic sentence is still what an Arabic sheet shows.
      expect(find.text('• The printer reported no progress.'), findsOneWidget);
      // The one thing the surface must never offer.
      expect(find.textContaining('Resend the job'), findsNothing);
    });

    testWidgets('a plan with no target printer names none and offers no continuation', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {
        'ok': true,
        'plan': planMap(targetPrinterId: null, targetPrinterName: null),
      };
      await pumpEntry(tester);
      await openSheet(tester);

      expect(find.textContaining('Continues on:'), findsNothing);
      expect(find.byKey(const Key('recovery-approve')), findsNothing);
      // The answer that sends nothing is still available, so the job can be closed out.
      expect(find.byKey(const Key('recovery-decline')), findsOneWidget);
    });
  });

  group('duplicate risk is shown as duplicate risk', () {
    testWidgets('the lead sentence names the units that may already be on paper', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {'ok': true, 'plan': planMap(duplicateRisk: true, unknown: 2)};
      await pumpEntry(tester);
      await openSheet(tester);

      final lead = tester.widget<Text>(find.byKey(const Key('recovery-lead'))).data;
      expect(
        lead,
        '2 units may already have printed and were never confirmed. They will not be resent unless you choose that.',
      );
      // Not softened into the sentence used when the safe pages are known.
      expect(
        find.text('The pages that did not print are known, and can be continued on the printer shown.'),
        findsNothing,
      );
    });

    testWidgets('without duplicate risk the lead is the known-pages sentence', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {'ok': true, 'plan': planMap(duplicateRisk: false)};
      await pumpEntry(tester);
      await openSheet(tester);

      final lead = tester.widget<Text>(find.byKey(const Key('recovery-lead'))).data;
      expect(
        lead,
        'The pages that did not print are known, and can be continued on the printer shown.',
      );
      expect(find.textContaining('may already have printed and were never confirmed'), findsNothing);
    });
  });

  group('a job with no plan gets a reason, not an empty screen with a button', () {
    testWidgets('the host reason and its evidence gaps are shown, and nothing can be sent', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {
        'ok': false,
        'error': 'NO_RECOVERY_PLAN',
        'evidenceGaps': ['journal entry for key-1'],
      };
      await pumpEntry(tester);
      await openSheet(tester);

      expect(
        find.text('There is no recovery plan for this job. The reason the engine gave:'),
        findsOneWidget,
      );
      expect(find.text('NO_RECOVERY_PLAN'), findsOneWidget);
      expect(find.text('• journal entry for key-1'), findsOneWidget);
      expect(find.byKey(const Key('recovery-approve')), findsNothing);
      expect(find.byKey(const Key('recovery-decline')), findsNothing);
      expect(find.byKey(const Key('recovery-close')), findsOneWidget);
    });

    testWidgets('a plan with nothing safe to resend offers no approval', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {
        'ok': true,
        'plan': planMap(toResend: 0, unknown: 0, duplicateRisk: false),
      };
      await pumpEntry(tester);
      await openSheet(tester);

      expect(find.byKey(const Key('recovery-approve')), findsNothing);
      expect(find.byKey(const Key('recovery-decline')), findsOneWidget);
      final lead = tester.widget<Text>(find.byKey(const Key('recovery-lead'))).data;
      expect(lead, 'No unit is known to have missed the paper; nothing is safe to resend.');
    });
  });

  group('a unit count is written out, never substituted into "unit(s)"', () {
    testWidgets('one uncertain unit reads as one unit, with the singular pronoun', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {'ok': true, 'plan': planMap(duplicateRisk: true, unknown: 1)};
      await pumpEntry(tester);
      await openSheet(tester);

      expect(
        tester.widget<Text>(find.byKey(const Key('recovery-lead'))).data,
        '1 unit may already have printed and was never confirmed. '
        'It will not be resent unless you choose that.',
      );
    });

    testWidgets('one unit to continue reads as one unit', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {
        'ok': true,
        'plan': planMap(duplicateRisk: false, unknown: 0, toResend: 1),
      };
      await pumpEntry(tester);
      await openSheet(tester);

      expect(find.text('Print the rest'), findsOneWidget);
    });
  });

  group('the entry point exists only when there is something to recover', () {
    testWidgets('nothing reported means no card and no key', (tester) async {
      sends = const {'ok': true, 'items': <Object?>[]};
      await pumpEntry(tester);

      expect(find.text('Jobs that stopped part-way - they need your decision'), findsNothing);
      expect(find.byKey(const Key('recovery-open-key-1')), findsNothing);
    });

    testWidgets('a refused list is not an invitation to recover', (tester) async {
      sends = const {'ok': false};
      await pumpEntry(tester);

      expect(find.text('Jobs that stopped part-way - they need your decision'), findsNothing);
    });

    testWidgets('a reported send opens the card under its own submission key', (tester) async {
      sends = {
        'ok': true,
        'items': [send(key: 'key-9')],
      };
      await pumpEntry(tester);

      expect(find.text('Jobs that stopped part-way - they need your decision'), findsOneWidget);
      // The key on the button is the one getInterruptedSends reported, not one made up here.
      expect(find.byKey(const Key('recovery-open-key-9')), findsOneWidget);
      expect(find.byKey(const Key('recovery-open-key-1')), findsNothing);
    });
  });

  group('the answer carries what the screen showed', () {
    testWidgets('an approval names the original key and the printer the plan showed', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {
        'ok': true,
        'plan': planMap(targetPrinterId: 'prn-42', targetPrinterName: 'Canon 7'),
      };
      await pumpEntry(tester);
      await openSheet(tester);
      expect(find.text('Continues on: Canon 7'), findsOneWidget);

      await tester.tap(find.byKey(const Key('recovery-approve')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      final call = calls.lastWhere((c) => c.method == 'answerRecoveryPlan');
      final args = call.arguments as Map<dynamic, dynamic>;
      expect(args['originalKey'], 'key-1');
      expect(args['approved'], true);
      expect(args['expectedTargetPrinterId'], 'prn-42');
    });

    testWidgets('a decline sends no approval and names the same key', (tester) async {
      sends = {
        'ok': true,
        'items': [send()],
      };
      plan = {'ok': true, 'plan': planMap()};
      await pumpEntry(tester);
      await openSheet(tester);

      await tester.tap(find.byKey(const Key('recovery-decline')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));

      final call = calls.lastWhere((c) => c.method == 'answerRecoveryPlan');
      final args = call.arguments as Map<dynamic, dynamic>;
      expect(args['approved'], false);
      expect(args['originalKey'], 'key-1');
    });
  });
}
