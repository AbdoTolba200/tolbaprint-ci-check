import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/replacement_links.dart';
import 'package:tolbaprint_flutter_ui/src/screens/recovery_plan_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/replacement_job_links.dart';

// __PKG__ below is the package name from flutter_ui/pubspec.yaml (sed it in; not visible to the author).

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// Records every call and answers from [answers]; a method not in [answers] returns null, which the bridge treats
/// as "host did not answer", exactly as a host that predates the method would.
class _Host {
  _Host(this.answers);
  final Map<String, Object? Function(Map<dynamic, dynamic>? args)> answers;
  final List<MethodCall> calls = [];

  void install() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      final answer = answers[call.method];
      return answer == null ? null : answer(call.arguments as Map<dynamic, dynamic>?);
    });
  }

  List<MethodCall> named(String method) => calls.where((c) => c.method == method).toList();
}

JobVm _job(String id, String key, String printer) => JobVm.fromMap({
      'id': id,
      'submissionKey': key,
      'printerName': printer,
      'documentName': 'doc-$id',
      'status': 'failed',
    });

void main() {
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
  });

  group('pure rules', () {
    test('originalJobIdFor maps the submission key to the row id, never guesses', () {
      final jobs = [_job('row-1', 'key-1', 'A'), _job('row-2', 'key-2', 'B')];
      expect(originalJobIdFor(jobs, 'key-2'), 'row-2');
      expect(originalJobIdFor(jobs, 'key-9'), isNull);
      expect(originalJobIdFor(jobs, ''), isNull);
    });

    test('replacementCandidates drops the original, linked jobs and ambiguous printer names', () {
      final jobs = [
        _job('orig', 'k', 'Office'),
        _job('a', 'ka', 'Lobby'),
        _job('b', 'kb', 'Twin'),
        _job('c', 'kc', 'Nowhere'),
        _job('d', 'kd', 'Lobby'),
      ];
      final out = replacementCandidates(
        jobs: jobs,
        printerNamesById: {'p1': 'Office', 'p2': 'Lobby', 'p3': 'Twin', 'p4': 'Twin'},
        originalJobId: 'orig',
        alreadyLinked: {'d'},
      );
      expect([for (final c in out) c.job.id], ['a']);
      expect(out.single.toPrinterId, 'p2');
    });
  });

  group('the widget reaches both host calls', () {
    testWidgets('lists what replacementJobsFor returned and sends linkReplacementJob with the exact ids', (tester) async {
      final host = _Host({
        'replacementJobsFor': (_) => {
              'ok': true,
              'links': [
                {'atMs': 1, 'originalJobId': 'orig', 'replacementJobId': 'done-1', 'fromPrinterId': 'p1', 'toPrinterId': 'p2'},
              ],
            },
        'linkReplacementJob': (_) => {'ok': true, 'links': []},
      })..install();
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(
          body: ReplacementJobLinks(
            bridge: bridge,
            originalJobId: 'orig',
            originalPrinterId: 'p1',
            candidates: [ReplacementCandidate(job: _job('new-7', 'k7', 'Lobby'), toPrinterId: 'p2')],
            arabic: false,
          ),
        ),
      ));
      await tester.pumpAndSettle();

      // Fixture-loaded guard: the host was asked and its answer is on screen.
      expect(host.named('replacementJobsFor').single.arguments, {'originalJobId': 'orig'});
      expect(find.byKey(const Key('replacement-link-done-1')), findsOneWidget);

      await tester.tap(find.byKey(const Key('replacement-link-open')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('replacement-candidate-new-7')));
      await tester.pumpAndSettle();

      expect(host.named('linkReplacementJob').single.arguments, {
        'originalJobId': 'orig',
        'replacementJobId': 'new-7',
        'fromPrinterId': 'p1',
        'toPrinterId': 'p2',
      });
      // The link is re-read afterwards, so the screen shows what the host holds, not what it hoped for.
      expect(host.named('replacementJobsFor').length, 2);
    });

    testWidgets('a refused link says it was not recorded, and an unreadable host is not "no links"', (tester) async {
      _Host({
        'replacementJobsFor': (_) => null,
        'linkReplacementJob': (_) => {'ok': false, 'links': []},
      }).install();
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);
      await tester.pumpWidget(MaterialApp(
        home: Scaffold(
          body: ReplacementJobLinks(
            bridge: bridge,
            originalJobId: 'orig',
            originalPrinterId: '',
            candidates: const [],
            arabic: false,
          ),
        ),
      ));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('replacement-links-empty')), findsNothing);
      expect(find.text('The links could not be read from the engine.'), findsOneWidget);
      // No recorded original printer: no link button, only the reason.
      expect(find.byKey(const Key('replacement-link-open')), findsNothing);
      expect(find.byKey(const Key('replacement-link-no-origin')), findsOneWidget);
    });
  });

  testWidgets('the recovery sheet itself reaches replacementJobsFor with the job row id', (tester) async {
    final host = _Host({
      'getPrinters': (_) => <Object?>[],
      'getJobs': (_) => [
            {'id': 'row-7', 'submissionKey': 'key-7', 'status': 'failed', 'printerName': 'Office'},
          ],
      'getRecoveryPlan': (_) => {
            'ok': true,
            'plan': {
              'jobId': 'key-7',
              'originalPrinterId': 'p1',
              'targetPrinterId': 'p2',
              'targetPrinterName': 'Lobby',
              'toResend': [
                {'copyIndex': 0, 'pageIndex': 3, 'sequenceIndex': 3, 'side': 0, 'stableKey': 'u3'},
              ],
            },
          },
      'replacementJobsFor': (_) => {'ok': true, 'links': []},
    })..install();
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await tester.runAsync(() => bridge.refreshData());
    // Fixture-loaded guard: if the job never loaded this test must fail here, not pass by showing nothing.
    expect(bridge.jobs.map((j) => j.id), ['row-7']);
    expect(bridge.jobs.single.submissionKey, 'key-7');

    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => TextButton(
            key: const Key('open-sheet'),
            onPressed: () => showRecoveryPlanSheet(context, bridge: bridge, submissionKey: 'key-7'),
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.byKey(const Key('open-sheet')));
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('recovery-approve')), findsOneWidget, reason: 'the plan did not load');
    expect(find.byKey(const Key('replacement-links')), findsOneWidget);
    expect(host.named('replacementJobsFor').single.arguments, {'originalJobId': 'row-7'});
    // The sheet never sends by itself.
    expect(host.named('answerRecoveryPlan'), isEmpty);
    expect(host.named('startRecoveryPart'), isEmpty);
  });
}
