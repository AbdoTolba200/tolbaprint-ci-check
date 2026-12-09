import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/history_query.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_state_words.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

const _ch = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
void _host(Future<Object?> Function(MethodCall) h) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, h);

void _hostBy(Map<String, Object?> answers) => _host((c) async => answers[c.method]);

Future<void> _pumpQueue(WidgetTester t, Map<String, Object?> answers) async {
  _hostBy(answers);
  await t.pumpWidget(MaterialApp(
    home: Scaffold(body: SingleChildScrollView(child: QueuePanel(key: UniqueKey(), bridge: TolbaBridge(), lang: 'en'))),
  ));
  await t.pumpAndSettle();
}

Map<String, Object?> _row(String id, {String state = 'QUEUED', String printer = 'Office'}) => {
      'jobId': id,
      'printerId': 'p1',
      'printerName': printer,
      'state': state,
      'estimateConfidence': 'UNKNOWN',
      'startsInMs': null,
      'finishesInMs': null,
      'holdKind': null,
      'holdReason': null,
      'estimateBasisSends': null,
    };

/// 8.54: the queue printed the host's own status code in the row title - "HP LaserJet · FAILED" -
/// while the history printed a word for the same job from a table of its own. The row closes when
/// every state the queue can receive is worded from one table, an unknown state says something
/// instead of nothing, and no host identifier reaches the screen.
///
/// What this proves: the title shows the word and not the code; the history's word for the same
/// state is the same word, from the same table; a state the table does not know is a sentence that
/// also says where to look, with the code nowhere on the screen; the code stays reachable on the
/// row's key and in the log, written once per job and state rather than on every rebuild; and every
/// state the host can actually send has a word, in both languages.
///
/// Red by mutation: put the raw state back in the title (tests 1 and 2), delete a state from
/// jobStateWords (test 3), drop the help line or the log call (test 2), or log on every build
/// (test 2's last assertion), or copy the state words back into history_tiles' own table (test 1's
/// history half stops matching the queue's half as soon as the two are edited apart).
///
/// What it does NOT cover: the words themselves are not checked against the host's meaning - the
/// table says DONE is "Finished", which is the queue's state and not a claim that the printer
/// confirmed paper. The help line says the job is still in this queue and points at the printer's
/// own panel; it does not prove the printer has the job, because an unknown state is exactly the
/// case where the app cannot know that. And it does not prove no other screen prints a raw state:
/// the history screen's list and the live job screen draw their own rows.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_ch, null));

  testWidgets('Row8_54TheQueueRowShowsTheStateAsAWordAndTheHistoryShowsTheSameWord', (t) async {
    await _pumpQueue(t, {
      'getQueueRows': {
        'rows': [_row('k1', state: 'FAILED'), _row('k2', state: 'QUEUED')],
      },
    });

    final failedRow = find.byKey(const ValueKey('queue-k1'));
    expect(failedRow, findsOneWidget);

    // The word, in the title.
    expect(find.descendant(of: failedRow, matching: find.textContaining('Failed')), findsOneWidget);
    // The host's code, nowhere the person can read it.
    expect(
      find.descendant(of: failedRow, matching: find.textContaining('FAILED')),
      findsNothing,
      reason: 'the title must not carry the host code: that is the defect the row names',
    );
    // A queued job reads as waiting, not as QUEUED.
    expect(find.descendant(of: find.byKey(const ValueKey('queue-k2')), matching: find.textContaining('Waiting')), findsOneWidget);
    expect(find.descendant(of: find.byKey(const ValueKey('queue-k2')), matching: find.textContaining('QUEUED')), findsNothing);

    // The same state, on the history surface, is the same word - one table, two readers.
    expect(resultLabel('en', HistoryResult.failed), 'Failed');
    expect(resultLabel('en', HistoryResult.active), 'In progress');
    expect(resultLabel('ar', HistoryResult.failed), 'فشلت');

    // The code is still on the row for diagnostics, reachable without being shown.
    expect(find.byKey(const ValueKey('queue-state-raw-k1-FAILED')), findsOneWidget);
  });

  testWidgets('Row8_54AnUnknownStateSaysSoAndWhereToLook', (t) async {
    final logs = <String>[];
    final original = debugPrint;
    debugPrint = (String? message, {int? wrapWidth}) {
      if (message != null) logs.add(message);
    };
    addTearDown(() => debugPrint = original);
    // And restored inside the body as well: the framework checks foundation
    // debug variables at the end of the test body, before tear-downs run, so a
    // value put back only by addTearDown is still changed when that check runs.
    try {

    final answers = {
      'getQueueRows': {
        'rows': [_row('u1', state: 'SOMETHING_NEW')],
      },
    };
    await _pumpQueue(t, answers);

    final row = find.byKey(const ValueKey('queue-u1'));
    expect(find.descendant(of: row, matching: find.textContaining('Unrecognised printer state')), findsOneWidget);
    // The sentence says what to do, not only that the app is puzzled.
    final help = find.byKey(const ValueKey('queue-state-unknown-u1'));
    expect(help, findsOneWidget);
    expect(
      t.widget<Text>(help).data,
      "The job is still in this queue. The printer's own panel is where to see what it is doing.",
    );
    // Still no host code anywhere the person can read.
    expect(
      find.descendant(of: row, matching: find.textContaining('SOMETHING_NEW')),
      findsNothing,
      reason: 'an unknown state is a sentence, not the code and not silence',
    );
    // Reachable as evidence, out of the person's reading path: on the row's key and in the log.
    expect(find.byKey(const ValueKey('queue-state-raw-u1-SOMETHING_NEW')), findsOneWidget);
    expect(logs.where((l) => l.contains('SOMETHING_NEW')).length, 1,
        reason: 'the host string must exist where diagnostics can reach it');

    // A second mount is not a second line: the log says it once per job and state, not once per build.
    await _pumpQueue(t, answers);
    expect(logs.where((l) => l.contains('SOMETHING_NEW')).length, 1);
    } finally {
      debugPrint = original;
    }
  });

  test('Row8_54EveryStateTheHostCanSendHasAWordInBothLanguages', () {
    // QueuedJobState, app/src/main/java/com/mtolba/printerhubpro/printing/PrintJobQueue.kt :3.
    const hostStates = ['QUEUED', 'RUNNING', 'PAUSED', 'CANCELED', 'DONE', 'FAILED'];
    for (final state in hostStates) {
      for (final lang in ['en', 'ar']) {
        final word = jobStateText(lang, state);
        expect(word, isNotEmpty, reason: '$state in $lang');
        expect(word, isNot(jobStateUnknownText(lang)), reason: '$state must be a known state, not an unknown one');
        expect(word, isNot(state), reason: '$state must read as a word, not as the host code it arrives as');
      }
    }
    // The two languages do not silently share one string.
    expect(jobStateText('en', 'FAILED'), isNot(jobStateText('ar', 'FAILED')));
    // A state the table has never seen is not guessed at.
    expect(jobStateWord('en', 'SOMETHING_NEW'), isNull);
    expect(jobStateWord('en', 'failed'), 'Failed', reason: 'the host may send either case');
    // The unknown pair is a sentence plus a next step, in both languages.
    for (final lang in ['en', 'ar']) {
      expect(jobStateUnknownText(lang), isNotEmpty);
      expect(jobStateUnknownHelpText(lang), isNotEmpty);
      expect(jobStateUnknownHelpText(lang), isNot(jobStateUnknownText(lang)));
    }
  });
}
