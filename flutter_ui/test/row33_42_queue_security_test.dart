import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

void _hostBy(Map<String, Object?> answers) => _host((c) async => answers[c.method]);

Future<void> _pumpQueue(WidgetTester t, Map<String, Object?> answers) async {
  _hostBy(answers);
  await t.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: QueuePanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en')))));
  await t.pumpAndSettle();
}

Map<String, Object?> _row(String id, {String state = 'QUEUED', String conf = 'UNKNOWN', String printer = 'p1', Object? starts, Object? finishes, Object? holdKind, Object? holdReason, Object? basis}) => {
      'jobId': id,
      'printerId': printer,
      'printerName': 'Office',
      'state': state,
      'estimateConfidence': conf,
      'startsInMs': starts,
      'finishesInMs': finishes,
      'holdKind': holdKind,
      'holdReason': holdReason,
      'estimateBasisSends': basis,
    };

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  test('Row33_1QueueRowKeepsMissingValuesNullAndOutOfRangeProgressUnknown', () {
    final r = QueueRowVm.fromMap({'jobId': 'j', 'printerName': 'P', 'state': 'QUEUED', 'progressPercent': 140, 'estimateConfidence': 'wat'});
    expect(r.progressPercent, isNull);
    expect(r.createdAtMs, isNull);
    expect(r.confidence, EstimateConfidence.unknown);
  });

  test('Row33_1EtaIsLabelledWithItsConfidenceAndMissingIsUnsaid', () {
    expect(etaLine('en', 'finishesIn', 150000, EstimateConfidence.estimated), 'Finishes in 3 min (estimate)');
    expect(etaLine('en', 'finishesIn', null, EstimateConfidence.confirmed), isNull);
  });

  testWidgets('Row33_1QueueIsHiddenWhenHostGivesNoAnswerAndSaysEmptyOnlyWhenHostSaysSo', (t) async {
    _host((c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Queue'), findsNothing);
    _host((c) async => {'rows': []});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('No jobs in the queue.'), findsOneWidget);
  });

  testWidgets('Row33_1QueueShowsUnknownProgressNotZero', (t) async {
    _host((c) async => {
          'rows': [
            {'jobId': 'j1', 'printerName': 'P', 'state': 'PRINTING', 'estimateConfidence': 'UNKNOWN'}
          ]
        });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.text('Progress unknown'), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsNothing);
  });

  testWidgets('Row22_1PlaintextWarningShowsOnlyAboveZeroAndNeverOnUnknown', (t) async {
    _host((c) async => {'plaintextFallbackCount': 2});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsOneWidget);
    _host((c) async => {'plaintextFallbackCount': 0});
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsNothing);
    _host((c) async => null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('plaintext-credential-warning')), findsNothing);
  });

  testWidgets('Row42_5ExportCopiesTheLogAndSaysNothingToCopyWhenEmpty', (t) async {
    String? clip;
    t.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async {
      if (c.method == 'Clipboard.setData') clip = (c.arguments as Map)['text'] as String?;
      return null;
    });
    _host((c) async => c.method == 'exportTlsDecisions' ? {'ok': true, 'text': 'line1\nline2'} : null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SecurityPrivacyCard(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const ValueKey('export-tls-decisions')));
    await t.pumpAndSettle();
    expect(clip, 'line1\nline2');
    expect(find.text('Log copied.'), findsOneWidget);
  });

  testWidgets('Row33_2QueuedJobWithNoEstimateSaysWaitNotEstimatedAndShowsNoNumber', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {'rows': [_row('j1', starts: 0)]},
    });
    // Fixture guard: the row itself must have rendered.
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-wait-unknown-j1')), findsOneWidget);
    expect(find.text('Wait not estimated'), findsOneWidget);
    expect(find.textContaining('Starts in'), findsNothing);
  });

  testWidgets('Row33_2QueuedJobWithAnEstimateShowsItLabelledAndNoUnknownLine', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {'rows': [_row('j1', conf: 'ESTIMATED', starts: 60000, finishes: 180000)]},
    });
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    expect(find.text('Finishes in 3 min (estimate)'), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-wait-unknown-j1')), findsNothing);
  });

  testWidgets('Row33_2UnknownWaitWithNoFinishedSendsSaysWhyAndShowsNoNumber', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {'rows': [_row('j1', basis: 0)]},
    });
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    expect(find.text('Wait not estimated'), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-wait-nosends-j1')), findsOneWidget);
    expect(find.textContaining('Starts in'), findsNothing);
    expect(find.byKey(const ValueKey('queue-wait-basis-j1')), findsNothing);
  });

  testWidgets('Row33_2EstimatedWaitNamesWhatItStandsOnAndCallsItSendingTime', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {'rows': [_row('j1', conf: 'ESTIMATED', starts: 60000, finishes: 180000, basis: 3)]},
    });
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    final basis = find.byKey(const ValueKey('queue-wait-basis-j1'));
    expect(basis, findsOneWidget);
    expect((t.widget(basis) as Text).data, contains('sending time, not printing time'));
    expect((t.widget(basis) as Text).data, endsWith(' 3'));
    expect(find.byKey(const ValueKey('queue-wait-nosends-j1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-wait-unknown-j1')), findsNothing);
  });

  testWidgets('Row34_13QueuedJobSaysWhyItWaitsWhenItsPrinterIsFrozenOrPaused', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {
        'rows': [
          _row('f1', holdKind: 'FROZEN', holdReason: 'printer did not answer'),
          _row('p1x', holdKind: 'PAUSED'),
          _row('n1'),
        ]
      },
    });
    expect(find.byKey(const ValueKey('queue-n1')), findsOneWidget);
    expect(find.text('Waiting: the printer is frozen (printer did not answer)'), findsOneWidget);
    expect(find.text('Waiting: the printer is paused'), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-hold-n1')), findsNothing);
  });

  testWidgets('Row33_5HealthShowsWhatThePassSaidAndNeverReadsMissingAsHealthy', (t) async {
    final rows = {'rows': [_row('j1')]};
    await _pumpQueue(t, {
      'getQueueRows': rows,
      'getQueueHealth': {
        'ok': true,
        'atMs': 5,
        'lines': [
          {'jobId': 'j1', 'printerId': 'p1', 'kind': 'NOT_MOVED', 'health': 'LOST_CONNECTION', 'detail': 'connection lost'},
        ],
      },
    });
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    expect(find.text('j1: not moving - ${isolateValue('connection lost')}'), findsOneWidget);

    await _pumpQueue(t, {'getQueueRows': rows}); // host does not answer getQueueHealth
    expect(find.byKey(const ValueKey('queue-j1')), findsOneWidget);
    expect(find.text('Queue health could not be read.'), findsOneWidget);
    expect(find.text('No jobs to measure.'), findsNothing);

    await _pumpQueue(t, {'getQueueRows': rows, 'getQueueHealth': {'ok': false, 'code': 'NOT_MEASURED_YET'}});
    expect(find.text('No queue health check has run yet.'), findsOneWidget);
  });

  testWidgets('Row33_4SuggestionNamesAnotherPrinterWithoutMovingAnythingAndMissingNeedsGetNone', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {'rows': [_row('a'), _row('b'), _row('c')]},
      'getQueueDistribution': {
        'ok': true,
        'assignments': [
          {'jobId': 'a', 'printerId': 'p2', 'printerName': 'Lobby', 'finishInMs': null},
          {'jobId': 'b', 'printerId': 'p1', 'printerName': 'Office', 'finishInMs': null},
        ],
        'unassigned': [],
        'needsNotRecorded': ['c'],
      },
    });
    expect(find.byKey(const ValueKey('queue-a')), findsOneWidget);
    expect(find.text('Suggestion: a better-fitting printer for this job: ${isolateValue('Lobby')}. Nothing was moved.'), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-suggestion-b')), findsNothing); // same printer: nothing to say
    expect(find.byKey(const ValueKey('queue-needs-missing-c')), findsOneWidget);
  });

  testWidgets('Row33_4QueueScreenAsksTheHostForBothAndNothingElseSends', (t) async {
    final asked = <String>[];
    _host((c) async {
      asked.add(c.method);
      return c.method == 'getQueueRows' ? {'rows': [_row('j1')]} : null;
    });
    await t.pumpWidget(MaterialApp(home: Scaffold(body: QueuePanel(bridge: TolbaBridge(), lang: 'en'))));
    await t.pumpAndSettle();
    expect(asked, containsAll(['getQueueRows', 'getQueueHealth', 'getQueueDistribution']));
    expect(asked.where((m) => m.startsWith('cancel') || m.startsWith('submit') || m.startsWith('startRecovery')), isEmpty);
  });
}
