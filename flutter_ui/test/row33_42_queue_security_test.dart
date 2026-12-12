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
    // 33.2: an estimate is phrased as one, in words, not as a bare countdown with a note after it.
    expect(etaLine('en', 'finishesIn', 150000, EstimateConfidence.estimated), 'Finishes in about 3 min');
    expect(etaLine('en', 'finishesIn', null, EstimateConfidence.confirmed), isNull);
    // A measured duration keeps its plain number and the provenance it always carried.
    expect(etaLine('en', 'finishesIn', 150000, EstimateConfidence.reported),
        'Finishes in 3 min (reported by the printer)');
    // Unknown is not a form at all: a number nothing vouched for is not printed.
    expect(etaLine('en', 'finishesIn', 150000, EstimateConfidence.unknown), isNull);
  });

  // 33.2: the same duration, once as the app's own projection and once as the printer's report, must
  // not read the same. The estimate says "about"; the reported one keeps its plain number; and a
  // duration whose level nothing stated is not shown at all instead of reading as measured.
  testWidgets('Row33_2TheSameDurationReadsDifferentlyWhenItIsAnEstimate', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {
        'rows': [
          {..._row('est', state: 'PRINTING', conf: 'ESTIMATED', finishes: 240000)},
          {..._row('rep', state: 'PRINTING', conf: 'REPORTED', finishes: 240000)},
          {..._row('unk', state: 'PRINTING', conf: 'UNKNOWN', finishes: 240000)},
        ],
      },
    });

    String finishesLine(String id) => t
        .widget<Text>(find.descendant(
          of: find.byKey(ValueKey('queue-$id')),
          matching: find.textContaining('Finishes in'),
        ))
        .data!;

    final estimated = finishesLine('est');
    final reported = finishesLine('rep');

    // The same four minutes, and they do not read the same.
    expect(estimated, isNot(reported));
    expect(estimated, 'Finishes in about 4 min');
    expect(reported, 'Finishes in 4 min (reported by the printer)');

    // The estimated one is hedged in its own words, and never claims the measurement.
    expect(estimated.toLowerCase(), contains('about'));
    expect(estimated.toLowerCase(), isNot(contains('reported')));
    expect(estimated.toLowerCase(), isNot(contains('confirmed')));

    // A duration nothing vouched for is not printed as a number at all.
    expect(
      find.descendant(
        of: find.byKey(const ValueKey('queue-unk')),
        matching: find.textContaining('Finishes in'),
      ),
      findsNothing,
    );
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
    // 33.2: an estimated duration now says "about" in the number itself instead of carrying a
    // bolted-on "(estimate)"; the label moved into the phrasing, which is the accepted change.
    expect(find.text('Finishes in about 3 min'), findsOneWidget);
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

  testWidgets('Row34_13QueuedJobSaysWhyItWaitsWhenItsPrinterIsFrozen', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {
        'rows': [
          _row('f1', holdKind: 'FROZEN', holdReason: 'printer did not answer'),
          _row('n1'),
        ]
      },
    });
    expect(find.byKey(const ValueKey('queue-n1')), findsOneWidget);
    // The reason is worded now, not appended in the host's own English: the same rule as the held line, so a frozen
    // Arabic row reads Arabic and no row carries the host's raw reason text.
    expect(find.text('The printer stopped answering, so the job waits.'), findsOneWidget);
    expect(find.textContaining('printer did not answer'), findsNothing,
        reason: 'the host\'s own reason text never reaches the row');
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

  // 33.1: the row has always carried the priority and the creation time from the host, and the screen
  // drew neither. Both are on the row now, under their own keys, and a row the host sent no time for
  // says so rather than losing the field.
  testWidgets('Row33_1QueueRowShowsPriorityAndCreationTimeAndNeverDropsEither', (t) async {
    const createdMs = 1765000000000;
    await _pumpQueue(t, {
      'getQueueRows': {
        'rows': [
          {..._row('j1', state: 'PRINTING'), 'priority': 'HIGH', 'createdAtMs': createdMs},
          _row('j2', state: 'PRINTING'),
        ],
      },
    });

    // Priority, in words, from the host's own value.
    final priority = t.widget<BidiText>(find.byKey(const ValueKey('queue-priority-j1')));
    expect(priority.text, 'Priority: High');

    // The creation time, compact. The expected clock reading is computed here from the same instant
    // rather than read back out of the widget, so the assertion is about the value and not the format.
    final at = DateTime.fromMillisecondsSinceEpoch(createdMs);
    final hh = at.hour.toString().padLeft(2, '0');
    final mm = at.minute.toString().padLeft(2, '0');
    final created = t.widget<BidiText>(find.byKey(const ValueKey('queue-created-j1')));
    expect(created.text, startsWith('Added '));
    expect(created.text, contains('$hh:$mm'));

    // A row the host sent no time for still shows the field: it is never silently dropped.
    final missing = t.widget<BidiText>(find.byKey(const ValueKey('queue-created-j2')));
    expect(missing.text, 'Added time not recorded');
    // The model's own default priority is drawn too, not omitted.
    expect(t.widget<BidiText>(find.byKey(const ValueKey('queue-priority-j2'))).text, 'Priority: Normal');
  });
  // 33.1: the hold and the release reach the host, and what the row shows afterwards is the host's
  // answer rather than what the button asked for. The refusal case is the one that matters: a host
  // saying no must leave the job looking exactly as it did.
  Map<String, Object?> heldRow({required bool held}) => {
        'jobId': 'j1',
        'printerId': 'p1',
        'printerName': 'Office',
        'state': held ? 'PAUSED' : 'QUEUED',
        'estimateConfidence': 'UNKNOWN',
        'heldByUser': held,
        if (held) 'heldReason': queueHoldReasonUser,
      };

  Future<void> pumpTall(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 2400);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: TolbaBridge(), lang: 'en'))),
    ));
    await t.pumpAndSettle();
  }

  testWidgets('Row33_1HoldSendsTheReasonAndTheRowComesBackHeldByTheHost', (t) async {
    final calls = <MethodCall>[];
    var held = false;
    _host((c) async {
      calls.add(c);
      switch (c.method) {
        case 'getQueueRows':
          return {'rows': [heldRow(held: held)]};
        case 'holdPrintJob':
          final args = c.arguments as Map? ?? const {};
          held = args['jobId'] == 'j1' && args['holdReason'] == queueHoldReasonUser;
          return {'ok': held};
        case 'releasePrintJob':
          held = false;
          return {'ok': true};
      }
      return null;
    });
    await pumpTall(t);
    final hold = find.byKey(const ValueKey('queue-hold-action-j1'));
    expect(hold, findsOneWidget);
    await t.ensureVisible(hold);
    await t.tap(hold);
    // The state immediately after the tap: the host was asked, with the row's own id and a reason.
    final holdCalls = calls.where((c) => c.method == 'holdPrintJob').toList();
    expect(holdCalls.length, 1);
    expect((holdCalls.single.arguments as Map)['jobId'], 'j1');
    expect((holdCalls.single.arguments as Map)['holdReason'], queueHoldReasonUser);
    await t.pumpAndSettle();
    // The row shows the host's answer: held, with its reason, and the release where the hold was.
    expect(find.byKey(const ValueKey('queue-hold-action-j1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-release-action-j1')), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-held-j1')), findsOneWidget);
    // And the release goes the same way.
    final release = find.byKey(const ValueKey('queue-release-action-j1'));
    await t.ensureVisible(release);
    await t.tap(release);
    expect(calls.where((c) => c.method == 'releasePrintJob').length, 1);
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('queue-hold-action-j1')), findsOneWidget);
    expect(find.byKey(const ValueKey('queue-held-j1')), findsNothing);
    await t.pumpWidget(const SizedBox());
    expect(t.takeException(), isNull);
  });

  testWidgets('Row33_1ARefusedHoldShowsTheRefusalAndLeavesTheRowAsItWas', (t) async {
    final calls = <MethodCall>[];
    _host((c) async {
      calls.add(c);
      if (c.method == 'getQueueRows') return {'rows': [heldRow(held: false)]};
      if (c.method == 'holdPrintJob') return {'ok': false};
      return null;
    });
    await pumpTall(t);
    final hold = find.byKey(const ValueKey('queue-hold-action-j1'));
    await t.ensureVisible(hold);
    await t.tap(hold);
    expect(calls.where((c) => c.method == 'holdPrintJob').length, 1);
    await t.pumpAndSettle();
    expect(find.text('The job could not be held.'), findsOneWidget);
    // Nothing was held: no release, no reason line, and the hold is still the only action on the row.
    expect(find.byKey(const ValueKey('queue-release-action-j1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-held-j1')), findsNothing);
    expect(find.byKey(const ValueKey('queue-hold-action-j1')), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    expect(t.takeException(), isNull);
  });
}
