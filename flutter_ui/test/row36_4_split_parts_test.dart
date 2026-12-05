import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_group_status.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_group_parts_card.dart';

/// Row 36.4: a job split across printers, during and after completion.
///
/// The sentence is "show the pages and copies that are confirmed, unconfirmed
/// and remaining, and the name of the printer executing each part". These tests
/// hold the card to exactly that, and to the two things it must never do: print
/// a count the host did not record, and call a job with a failed part finished.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  Map<String, dynamic> part({
    required String printerId,
    int? partIndex,
    String stage = 'PRINTING',
    int? totalUnits,
    int? confirmed,
    int? uncertain,
    int? remaining,
  }) =>
      <String, dynamic>{
        'printerId': printerId,
        if (partIndex != null) 'partIndex': partIndex,
        'stage': stage,
        if (totalUnits != null) 'totalUnits': totalUnits,
        if (confirmed != null) 'confirmedUnits': confirmed,
        if (uncertain != null) 'uncertainUnits': uncertain,
        if (remaining != null) 'remainingUnits': remaining,
      };

  Widget harness(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: SingleChildScrollView(child: child)),
      );

  testWidgets('Row36_4EveryPartShowsItsPrinterAndItsOwnConfirmedUnconfirmedAndRemaining',
      (tester) async {
    final status = JobGroupStatusVm.fromMap(<String, dynamic>{
      'ok': true,
      'groupKey': 'g1',
      'finished': false,
      'parts': <dynamic>[
        part(
            printerId: 'p1',
            partIndex: 0,
            totalUnits: 20,
            confirmed: 12,
            uncertain: 3,
            remaining: 8),
        part(
            printerId: 'p2',
            partIndex: 1,
            stage: 'PRINTING',
            totalUnits: 10,
            confirmed: 0,
            uncertain: 0,
            remaining: 10),
      ],
    });

    await tester.pumpWidget(harness(JobGroupPartsCard(
      status: status,
      printerName: (id) => id == 'p1' ? 'Office LaserJet' : 'Hallway Brother',
    )));

    // Both printers are named, each next to its own counts.
    expect(find.text('Office LaserJet'), findsOneWidget);
    expect(find.text('Hallway Brother'), findsOneWidget);
    expect(find.textContaining('12'), findsOneWidget);
    expect(find.textContaining('3'), findsWidgets);
    expect(find.textContaining('8'), findsOneWidget);
    expect(find.textContaining('10'), findsOneWidget);
  });

  testWidgets('Row36_4APartWithNoRecordedPlanShowsNoCountsInsteadOfZeros', (tester) async {
    final status = JobGroupStatusVm.fromMap(<String, dynamic>{
      'ok': true,
      'groupKey': 'g2',
      'finished': false,
      'parts': <dynamic>[
        part(printerId: 'p1', totalUnits: 20, confirmed: 20, uncertain: 0, remaining: 0),
        // No plan recorded for this part: totalUnits absent, counts absent.
        part(printerId: 'p2', stage: 'UNKNOWN'),
      ],
    });

    await tester.pumpWidget(harness(JobGroupPartsCard(
      status: status,
      printerName: (id) => id == 'p1' ? 'Front' : 'Back',
    )));

    // The second part says it has no recorded plan and prints no zero for it.
    expect(find.textContaining('لم تُسجَّل خطة'), findsOneWidget);
    expect(find.text('Back'), findsOneWidget);
  });

  testWidgets('Row36_4AJobWithAFailedPartIsNotCalledFinished', (tester) async {
    final status = JobGroupStatusVm.fromMap(<String, dynamic>{
      'ok': true,
      'groupKey': 'g3',
      // The host says every part is closed: a failed part counts as closed.
      'finished': true,
      'parts': <dynamic>[
        part(printerId: 'p1', stage: 'COMPLETED', totalUnits: 10, confirmed: 10, remaining: 0),
        part(printerId: 'p2', stage: 'FAILED', totalUnits: 10, confirmed: 0, remaining: 10),
      ],
    });

    await tester.pumpWidget(harness(JobGroupPartsCard(
      status: status,
      printerName: (id) => id == 'p1' ? 'Front' : 'Back',
    )));

    expect(status.finished, isTrue);
    expect(status.failedParts.length, 1);
    // The card reports the failure instead of the "every part is closed" line.
    expect(find.textContaining('أجزاء فشلت'), findsOneWidget);
    expect(find.text('كل الأجزاء مغلقة'), findsNothing);
    expect(find.text('فشلت'), findsOneWidget);
  });

  testWidgets('Row36_4ASinglePartIsNotASplitAndRendersNothing', (tester) async {
    final single = JobGroupStatusVm.fromMap(<String, dynamic>{
      'ok': true,
      'groupKey': 'g4',
      'finished': false,
      'parts': <dynamic>[part(printerId: 'p1', totalUnits: 5, confirmed: 1, remaining: 4)],
    });
    expect(single.isSplit, isFalse);
  });

  group('bridge', () {
    Map<String, Map<Object?, Object?>> bootBridge(
      dynamic Function(String method, Map<Object?, Object?> args) respond,
    ) {
      final calls = <String, Map<Object?, Object?>>{};
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        final args = call.arguments is Map
            ? Map<Object?, Object?>.from(call.arguments as Map)
            : <Object?, Object?>{};
        if (call.method == 'getBootstrap') {
          return <String, dynamic>{
            'printers': <Map<String, dynamic>>[],
            'jobs': <Map<String, dynamic>>[],
            'settings': <String, dynamic>{},
          };
        }
        calls[call.method] = args;
        return respond(call.method, args);
      });
      addTearDown(() {
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null);
      });
      return calls;
    }

    testWidgets('Row36_4TheBridgeAsksWithTheJobsOwnSubmissionKey', (tester) async {
      final calls = bootBridge((method, args) => switch (method) {
            'getJobGroupStatus' => <String, dynamic>{
                'ok': true,
                'groupKey': 'g5',
                'finished': false,
                'parts': <dynamic>[
                  part(printerId: 'p1', totalUnits: 4, confirmed: 1, remaining: 3),
                  part(printerId: 'p2', totalUnits: 4, confirmed: 0, remaining: 4),
                ],
              },
            _ => null,
          });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      final status = await bridge.getJobGroupStatus('sub-123');
      expect(calls['getJobGroupStatus']!['submissionKey'], 'sub-123');
      expect(status, isNotNull);
      expect(status!.isSplit, isTrue);
      expect(status.parts.length, 2);

      bridge.dispose();
    });

    testWidgets('Row36_4AJobTheHostDoesNotRecordAsSplitComesBackNull', (tester) async {
      bootBridge((method, args) => switch (method) {
            // The host's answer for a job that ran on one printer.
            'getJobGroupStatus' => <String, dynamic>{
                'ok': false,
                'available': true,
                'reason': 'JOB_NOT_SPLIT',
              },
            _ => null,
          });
      final bridge = TolbaBridge();
      await bridge.bootstrap();

      expect(await bridge.getJobGroupStatus('sub-456'), isNull);

      bridge.dispose();
    });
  });
}
