import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/models/undo_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_ack_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

Map<String, dynamic> _held({int remainingMs = 3000, bool undoPossible = true}) => {
      'ok': true,
      'state': 'HELD',
      'holdId': 'h1',
      'remainingMs': remainingMs,
      'label': 'Held before sending',
      'printerName': 'Office HP',
      'failureCode': null,
      'failureKey': null,
      'undoPossible': undoPossible,
    };

void main() {
  test('strings exist in both languages', () {
    for (final k in undoHoldStringKeys) {
      expect(undoHoldText('ar', k).trim().isNotEmpty, isTrue, reason: k);
      expect(undoHoldText('en', k).trim().isNotEmpty, isTrue, reason: k);
    }
    expect(undoHoldCountdown('en', 3), contains('3'));
    // Dropped holds: the count is written out, not glued to a noun.
    expect(undoHoldDropped('en', 1), contains('1 held job.'));
    expect(undoHoldDropped('en', 2), contains('2 held jobs'));
    expect(undoHoldDropped('en', 2), isNot(contains('Nothing was printed')));
    expect(undoHoldDropped('ar', 1), contains('واحدة'));
    expect(undoHoldDropped('ar', 2), contains('وظيفتين'));
    expect(undoHoldDropped('ar', 5), contains('5 وظائف'));
    expect(undoHoldDropped('ar', 11), contains('11 وظيفة'));
    expect(undoHoldDropped('ar', 11), isNot(contains('وظائف')));
  });

  test('the hold-end effects table says what each state costs', () {
    for (final kind in const [UndoHoldKind.held, UndoHoldKind.dispatching, UndoHoldKind.other]) {
      final e = holdEndEffects(kind);
      expect(e.isFinal, isFalse, reason: '$kind is not final');
      expect(e.clearPinStore, isFalse, reason: '$kind keeps the PIN store');
      expect(e.clearPinField, isFalse, reason: '$kind keeps the PIN text');
      expect(e.followJob, isFalse, reason: '$kind has no job to follow');
    }
    final sent = holdEndEffects(UndoHoldKind.dispatched);
    expect([sent.isFinal, sent.clearPinStore, sent.clearPinField, sent.followJob],
        [true, true, true, true]);
    for (final kind in const [UndoHoldKind.cancelled, UndoHoldKind.failed, UndoHoldKind.unknownHold]) {
      final e = holdEndEffects(kind);
      expect([e.isFinal, e.clearPinStore, e.clearPinField, e.followJob],
          [true, true, false, false], reason: '$kind');
    }
  });

  test('the held flag is read tolerantly', () {
    expect(undoHeldFlag(true), isTrue);
    expect(undoHeldFlag(1), isTrue);
    expect(undoHeldFlag('true'), isTrue);
    expect(undoHeldFlag(' TRUE '), isTrue);
    expect(undoHeldFlag(false), isFalse);
    expect(undoHeldFlag(0), isFalse);
    expect(undoHeldFlag('false'), isFalse);
    expect(undoHeldFlag(null), isFalse);
    expect(undoHeldFlag(<String, dynamic>{}), isFalse);
  });

  test('every engine state maps to its own kind, and only HELD can be undone', () {
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'DISPATCHING'})!.kind, UndoHoldKind.dispatching);
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'DISPATCHED'})!.kind, UndoHoldKind.dispatched);
    final cancelled = UndoHoldVm.fromMap({'ok': true, 'state': 'CANCELLED', 'undoPossible': true})!;
    expect(cancelled.kind, UndoHoldKind.cancelled);
    expect(cancelled.canCancel, isFalse);
    expect(cancelled.undoPossible, isFalse);
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'CANCELLED'})!.isOver, isTrue);
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'DISPATCHED'})!.isOver, isTrue);
    final uncertain = UndoHoldVm.fromMap({
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'OUTCOME_UNCERTAIN',
    })!;
    expect(uncertain.outcomeUncertain, isTrue);
    expect(uncertain.mayHavePrinted, isFalse, reason: 'its own code, said in its own words');
  });

  test('the reader is tolerant: unknown states are never a hold', () {
    expect(UndoHoldVm.fromMap(_held())!.kind, UndoHoldKind.held);
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'FAILED', 'failureCode': 'DISPATCH_FAILED'})!.kind,
        UndoHoldKind.failed);
    expect(UndoHoldVm.fromMap({'ok': true, 'state': 'UNKNOWN_HOLD'})!.kind, UndoHoldKind.unknownHold);
    final odd = UndoHoldVm.fromMap({'ok': true, 'state': 'SOMETHING_NEW', 'undoPossible': true})!;
    expect(odd.kind, UndoHoldKind.other);
    expect(odd.isHeld, isFalse);
    expect(odd.undoPossible, isFalse, reason: 'a state we do not know is never undoable');
    expect(UndoHoldVm.fromMap({'ok': false}), isNull);
    expect(UndoHoldVm.fromMap(null), isNull);
  });

  test('failure fields are kept only on a failure', () {
    final held = UndoHoldVm.fromMap({
      'ok': true,
      'state': 'HELD',
      'failureCode': 'DISPATCH_FAILED',
      'failureKey': 'k',
    })!;
    expect(held.failureCode, isNull);
    expect(held.failureKey, isNull);
    expect(held.failureMessage, '');
    final failed = UndoHoldVm.fromMap({
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'INTERRUPTED_SEND_DECISION_REQUIRED',
      'failureKey': 'k1',
      'failureMessage': 'reason the engine gave',
    })!;
    expect(failed.needsInterruptedDecision, isTrue);
    expect(failed.failureKey, 'k1');
    expect(failed.failureMessage, 'reason the engine gave');
    expect(failed.undoPossible, isFalse);
  });

  Future<List<String>> pump(
    WidgetTester tester, {
    required List<Map<String, dynamic>?> answers,
    List<String>? calls,
    Future<Map<String, dynamic>?> Function(String holdId)? undo,
    String lang = 'en',
  }) async {
    final recorded = calls ?? <String>[];
    var index = 0;
    await tester.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: UndoHoldCard(
          load: () async {
            recorded.add('load');
            final answer = index < answers.length ? answers[index] : answers.last;
            index++;
            return answer;
          },
          undo: (holdId) async {
            recorded.add('undo:$holdId');
            return undo == null ? {'ok': true} : await undo(holdId);
          },
          onInterrupted: (key) async => recorded.add('interrupted:$key'),
        ),
      ),
    ));
    await tester.pump();
    return recorded;
  }

  testWidgets('held: countdown, undo sends the hold id, note says undo is still possible',
      (tester) async {
    final calls = <String>[];
    await pump(tester, answers: [_held()], calls: calls);
    expect(find.textContaining('Sends in'), findsOneWidget);
    expect(find.textContaining('can undo until'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('undo-hold-undo')));
    await tester.pump();
    expect(calls.contains('undo:h1'), isTrue);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('the countdown reaching zero does not stop the polling', (tester) async {
    final calls = <String>[];
    // Still HELD with nothing left on the clock, then still HELD: the dispatch
    // happens on the engine's timer, so the card must keep asking.
    await pump(tester, answers: [_held(remainingMs: 0), _held(remainingMs: 0)], calls: calls);
    expect(find.textContaining('Waiting for the engine to report'), findsOneWidget);
    final loadsBefore = calls.where((c) => c == 'load').length;
    await tester.pump(const Duration(seconds: 3));
    expect(calls.where((c) => c == 'load').length, greaterThan(loadsBefore));
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('once it leaves HELD the window is over and no undo is offered', (tester) async {
    final calls = <String>[];
    await pump(tester, answers: [_held(), {'ok': true, 'state': 'SENT'}], calls: calls);
    await tester.pump(const Duration(seconds: 3));
    expect(find.textContaining('can no longer cancel'), findsOneWidget);
    expect(find.textContaining('has been sent'), findsNothing);
    expect(find.textContaining('can still be undone'), findsNothing);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a dispatch failure says the job may already have printed', (tester) async {
    final calls = <String>[];
    await pump(tester,
        answers: [
          {'ok': true, 'state': 'FAILED', 'failureCode': 'DISPATCH_FAILED'},
        ],
        calls: calls);
    expect(find.textContaining('may already have printed'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a refused send shows the reason, in the language the screen speaks',
      (tester) async {
    // Gate run 48218091749: the card said "The job was not accepted. Nothing changed on the app side."
    // while the engine's refusal carried the reason, so nothing on the screen said what to fix.
    //
    // 51.71: the reason now travels in both languages. It used to be the host's Arabic sentence alone,
    // so an English screen read Arabic at the one line that said what to fix; wording the code instead
    // would have lost the tray, which only the host knows.
    const reasonAr = 'لا درج مطابق للمطلوب. لن تُرسل المهمة الآن.';
    const reasonEn =
        'The tray the job asks for is no longer declared by the printer: Tray 2. The job is not being sent now; choose an available tray or try again.';
    await pump(tester,
        answers: [
          {
            'ok': true,
            'state': 'FAILED',
            'failureCode': 'PRINT_DECISION_CHANGED',
            'failureMessage': reasonAr,
            'failureMessageEn': reasonEn,
          },
        ],
        calls: []);
    expect(find.textContaining(reasonEn), findsOneWidget);
    expect(find.textContaining('Tray 2'), findsOneWidget,
        reason: 'the reason names the tray; a generic "something changed" would not');
    expect(find.textContaining(reasonAr), findsNothing,
        reason: 'an English screen must not read the Arabic sentence');
    expect(find.textContaining('Nothing changed on the app side'), findsNothing);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));

    await pump(tester,
        answers: [
          {
            'ok': true,
            'state': 'FAILED',
            'failureCode': 'PRINT_DECISION_CHANGED',
            'failureMessage': reasonAr,
            'failureMessageEn': reasonEn,
          },
        ],
        calls: [],
        lang: 'ar');
    expect(find.textContaining(reasonAr), findsOneWidget,
        reason: 'an Arabic screen reads the Arabic sentence, with the same reason in it');
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('an interrupted-send failure hands the key to the host once', (tester) async {
    final calls = <String>[];
    await pump(
        tester,
        answers: [
          {
            'ok': true,
            'state': 'FAILED',
            'failureCode': 'INTERRUPTED_SEND_DECISION_REQUIRED',
            'failureKey': 'k1',
          },
        ],
        calls: calls);
    expect(calls.where((c) => c == 'interrupted:k1').length, 1);
    expect(find.textContaining('needs your decision'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
    expect(calls.where((c) => c == 'interrupted:k1').length, 1);
  });

  testWidgets('an unknown hold is reported as unknown, with no undo', (tester) async {
    final calls = <String>[];
    await pump(tester,
        answers: [
          {'ok': true, 'state': 'UNKNOWN_HOLD'},
        ],
        calls: calls);
    expect(find.textContaining('could not confirm'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('Arabic renders', (tester) async {
    await pump(tester, answers: [_held()], lang: 'ar');
    expect(find.text('الوظيفة في مهلة التراجع'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('an engine failure event refreshes the card at once', (tester) async {
    final calls = <String>[];
    final failure = ValueNotifier<Map<String, dynamic>?>(null);
    addTearDown(failure.dispose);
    var index = 0;
    final answers = <Map<String, dynamic>?>[
      _held(),
      {'ok': true, 'state': 'FAILED', 'failureCode': 'DISPATCH_FAILED'},
    ];
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          refreshOn: failure,
          load: () async {
            calls.add('load');
            final answer = index < answers.length ? answers[index] : answers.last;
            index++;
            return answer;
          },
          undo: (id) async {
            calls.add('undo:$id');
            return {'ok': true};
          },
          onInterrupted: (key) async => calls.add('interrupted:$key'),
        ),
      ),
    ));
    await tester.pump();
    expect(find.textContaining('may already have printed'), findsNothing);
    // The engine announces the failure on the event channel.
    failure.value = {'holdId': 'h1', 'failureCode': 'DISPATCH_FAILED'};
    // One pump for the load the event started, one for the frame it rebuilds.
    await tester.pump();
    await tester.pump();
    expect(find.textContaining('may already have printed'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('undo refused as already dispatched says so', (tester) async {
    final calls = <String>[];
    await pump(
      tester,
      answers: [_held()],
      calls: calls,
      undo: (id) async => {'outcome': 'ALREADY_DISPATCHED', 'hold': {'state': 'DISPATCHED'}},
    );
    await tester.tap(find.byKey(const ValueKey('undo-hold-undo')));
    await tester.pump();
    expect(find.textContaining('already sent to the printer'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a late HELD answer never overwrites a newer FAILED one', (tester) async {
    final failure = ValueNotifier<Map<String, dynamic>?>(null);
    addTearDown(failure.dispose);
    final first = Completer<Map<String, dynamic>?>();
    var calls = 0;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          refreshOn: failure,
          load: () {
            calls++;
            if (calls == 1) return first.future;
            return Future.value({'ok': true, 'state': 'FAILED', 'failureCode': 'DISPATCH_FAILED'});
          },
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
        ),
      ),
    ));
    failure.value = {'holdId': 'h1', 'failureCode': 'DISPATCH_FAILED'};
    await tester.pump();
    expect(find.textContaining('may already have printed'), findsOneWidget);
    first.complete(_held());
    await tester.pump();
    expect(find.textContaining('may already have printed'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  // 34.2: the card the send leaves the user on follows the journal. Gate run 48268604097: the journal
  // and the device agreed the job finished (ACCEPTED -> PRINTING -> COMPLETED on job=100) while the
  // screen still said only that the engine had reported the job sent, so a person standing there could
  // not see it happen.
  Map<String, dynamic> sent(Map<String, dynamic> journal) => {
        'ok': true,
        'state': 'DISPATCHED',
        'holdId': 'h1',
        'printerName': 'Office HP',
        'undoPossible': false,
        ...journal,
      };

  testWidgets('a sent job keeps following the journal: printing, then confirmed by the printer',
      (tester) async {
    final calls = <String>[];
    await pump(tester, answers: [
      _held(),
      sent({'journalStage': 'PRINTING', 'journalDetail': 'IPP Get-Job-Attributes jobId=100 state=processing'}),
      sent({'journalStage': 'COMPLETED', 'journalDetail': 'IPP Get-Job-Attributes jobId=100 state=completed'}),
    ], calls: calls);
    expect(find.textContaining('can undo until'), findsOneWidget);

    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.textContaining('printing this job'), findsOneWidget,
        reason: 'the printer reported it is running, so the card says so where the user is');
    expect(find.textContaining('can no longer cancel'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);

    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.text('Confirmed by printer'), findsOneWidget);
    expect(find.textContaining('jobId=100 state=completed'), findsOneWidget,
        reason: 'the sentence the journal rested the move on travels with it');

    // Settled: nothing more is coming, so the card stops asking.
    final loads = calls.where((c) => c == 'load').length;
    await tester.pump(const Duration(seconds: 8));
    expect(calls.where((c) => c == 'load').length, loads);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a sent job keeps asking when the journal has not written its stage yet', (tester) async {
    // Gate run 48279544236: the hold turns DISPATCHED as the send begins, which can be before the
    // journal holds the job at all. The card read that empty stage as "nothing to follow" and stopped
    // asking for good, so it sat on "The job was sent" while the journal went to COMPLETED.
    final calls = <String>[];
    await pump(tester, answers: [
      _held(),
      sent(const {}),
      sent({'journalStage': 'PRINTING'}),
      sent({'journalStage': 'COMPLETED', 'journalDetail': 'IPP Get-Job-Attributes jobId=100 state=completed'}),
    ], calls: calls);
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.text('The job was sent'), findsOneWidget);
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.textContaining('printing this job'), findsOneWidget);
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.text('Confirmed by printer'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a hold with no journal stage still says only that the job was sent', (tester) async {
    final calls = <String>[];
    await pump(tester, answers: [_held(), sent(const {})], calls: calls);
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.text('The job was sent'), findsOneWidget);
    expect(find.text('Confirmed by printer'), findsNothing,
        reason: 'absent is not a stage: the card must not claim a confirmation nobody reported');
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a journal failure shows the sentence the journal recorded', (tester) async {
    final calls = <String>[];
    await pump(tester, answers: [
      _held(),
      sent({'journalStage': 'FAILED', 'journalDetail': 'the printer rejected the job'}),
    ], calls: calls);
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.textContaining('did not finish this job'), findsOneWidget);
    expect(find.textContaining('the printer rejected the job'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('no answer does not hide the card or invent a state', (tester) async {
    final answers = <Map<String, dynamic>?>[_held(), null];
    var index = 0;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          load: () async => answers[index < answers.length ? index++ : answers.length - 1],
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(seconds: 3));
    expect(find.byKey(const ValueKey('undo-hold-card')), findsOneWidget);
    expect(find.textContaining('Could not refresh'), findsOneWidget);
    // The countdown ran out during the three seconds above, so the card says it
    // is waiting for the engine instead of counting. What matters here is that it
    // still shows the hold and invents nothing.
    expect(find.textContaining('Waiting for the engine to report'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a dispatched job is titled sent, and only because the engine said so',
      (tester) async {
    await pump(tester, answers: [
      {'ok': true, 'state': 'DISPATCHED', 'holdId': 'h1', 'remainingMs': 0, 'undoPossible': false}
    ]);
    expect(find.text('The job was sent'), findsOneWidget);
    expect(find.textContaining('engine reported that the job was sent'), findsOneWidget);
    expect(find.textContaining('can still be undone'), findsNothing);
    expect(find.textContaining('can no longer cancel'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a cancelled job says it was cancelled, and claims no send', (tester) async {
    await pump(tester, answers: [
      {'ok': true, 'state': 'CANCELLED', 'holdId': 'h1', 'remainingMs': 0, 'undoPossible': false}
    ]);
    expect(find.text('The job was cancelled'), findsOneWidget);
    expect(find.textContaining('cancelled before sending'), findsOneWidget);
    expect(find.textContaining('can no longer cancel'), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('dispatching is its own in-between state', (tester) async {
    await pump(tester, answers: [
      {'ok': true, 'state': 'DISPATCHING', 'holdId': 'h1', 'remainingMs': 0, 'undoPossible': false}
    ]);
    expect(find.text('This job is being sent'), findsOneWidget);
    expect(find.textContaining('has not reported the result yet'), findsOneWidget);
    expect(find.textContaining('can no longer cancel'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('an uncertain outcome says so and offers no retry', (tester) async {
    await pump(tester, answers: [
      {'ok': true, 'state': 'FAILED', 'failureCode': 'OUTCOME_UNCERTAIN', 'remainingMs': 0}
    ]);
    expect(find.textContaining('could not confirm the outcome'), findsOneWidget);
    expect(find.textContaining('check the printer'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a state this build does not know is shown as unknown, never as a hold',
      (tester) async {
    await pump(tester, answers: [
      {'ok': true, 'state': 'SOMETHING_NEW', 'undoPossible': true}
    ]);
    expect(find.textContaining('state this version does not know'), findsOneWidget);
    expect(find.byKey(const ValueKey('undo-hold-undo')), findsNothing);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a CANCELLED undo says the job was cancelled, not sent', (tester) async {
    await pump(tester,
        answers: [_held()], undo: (id) async => {'ok': true, 'outcome': 'CANCELLED'});
    await tester.tap(find.byKey(const ValueKey('undo-hold-undo')));
    await tester.pump();
    expect(find.textContaining('cancelled before sending'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a FAILED_AFTER_DISPATCH undo says the job may have printed', (tester) async {
    await pump(tester,
        answers: [_held()], undo: (id) async => {'ok': true, 'outcome': 'FAILED_AFTER_DISPATCH'});
    await tester.tap(find.byKey(const ValueKey('undo-hold-undo')));
    await tester.pump();
    expect(find.textContaining('did not stop the job'), findsOneWidget);
    // The line starts a new sentence in the copy, so it is capitalised.
    expect(find.textContaining('Check the printer'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('the end is reported once, even when later answers keep arriving',
      (tester) async {
    final ended = <UndoHoldKind>[];
    final refresh = ValueNotifier<Map<String, dynamic>?>(null);
    addTearDown(refresh.dispose);
    var answer = _held();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          refreshOn: refresh,
          load: () async => answer,
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
          onEnded: ended.add,
        ),
      ),
    ));
    await tester.pump();
    expect(ended, isEmpty, reason: 'still held');
    answer = {'ok': true, 'state': 'CANCELLED', 'holdId': 'h1', 'remainingMs': 0};
    refresh.value = {'holdId': 'h1'};
    await tester.pump();
    expect(ended, [UndoHoldKind.cancelled]);
    // Two more answers after the end: a dispatched state and a second cancel.
    // Neither may report the end again.
    answer = {'ok': true, 'state': 'DISPATCHED', 'holdId': 'h1', 'remainingMs': 0};
    refresh.value = {'holdId': 'h1', 'n': 2};
    await tester.pump();
    answer = {'ok': true, 'state': 'CANCELLED', 'holdId': 'h1', 'remainingMs': 0};
    refresh.value = {'holdId': 'h1', 'n': 3};
    await tester.pump();
    expect(ended, [UndoHoldKind.cancelled]);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('a job that may have printed asks the screen for an acknowledgement',
      (tester) async {
    var asked = 0;
    final refresh = ValueNotifier<Map<String, dynamic>?>(null);
    addTearDown(refresh.dispose);
    var answer = _held();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          refreshOn: refresh,
          load: () async => answer,
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
          onUncertain: () => asked++,
        ),
      ),
    ));
    await tester.pump();
    expect(asked, 0);
    answer = {'ok': true, 'state': 'FAILED', 'failureCode': 'DISPATCH_FAILED', 'remainingMs': 0};
    refresh.value = {'holdId': 'h1'};
    await tester.pump();
    expect(asked, 1);
    answer = {'ok': true, 'state': 'FAILED', 'failureCode': 'OUTCOME_UNCERTAIN', 'remainingMs': 0};
    refresh.value = {'holdId': 'h1', 'n': 2};
    await tester.pump();
    expect(asked, 1, reason: 'asked once, not once per answer');
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('the dismiss control appears only once the hold is over', (tester) async {
    var dismissed = 0;
    final answers = <Map<String, dynamic>?>[
      _held(),
      {'ok': true, 'state': 'DISPATCHED', 'holdId': 'h1', 'remainingMs': 0},
    ];
    var index = 0;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          load: () async => answers[index < answers.length ? index++ : answers.length - 1],
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
          onDismiss: () => dismissed++,
        ),
      ),
    ));
    await tester.pump();
    expect(find.byKey(const ValueKey('undo-hold-dismiss')), findsNothing,
        reason: 'a held job has nothing to dismiss');
    await tester.pump(const Duration(seconds: 3));
    await tester.tap(find.byKey(const ValueKey('undo-hold-dismiss')));
    expect(dismissed, 1);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('DISPATCHING keeps polling until the engine reports the result', (tester) async {
    final ended = <UndoHoldKind>[];
    final answers = <Map<String, dynamic>?>[
      _held(),
      {'ok': true, 'state': 'DISPATCHING', 'holdId': 'h1', 'remainingMs': 0},
      {'ok': true, 'state': 'DISPATCHED', 'holdId': 'h1', 'remainingMs': 0},
    ];
    var index = 0;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          load: () async => answers[index < answers.length ? index++ : answers.length - 1],
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
          onEnded: ended.add,
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(seconds: 2));
    expect(find.text('This job is being sent'), findsOneWidget);
    expect(ended, isEmpty, reason: 'not final yet: Print stays off, the PIN store stays');
    await tester.pump(const Duration(seconds: 2));
    expect(find.text('The job was sent'), findsOneWidget);
    expect(ended, [UndoHoldKind.dispatched]);
    await tester.pump(const Duration(seconds: 5));
  });

  testWidgets('the acknowledgement dialog sends nothing on cancel', (tester) async {
    bool? answer;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: Builder(
          builder: (context) => ElevatedButton(
            onPressed: () async {
              answer = await showPrinterAckDialog(context, languageCode: 'en');
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('printer-ack-dialog')), findsOneWidget);
    expect(find.textContaining('Did you check the printer'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('printer-ack-cancel')));
    await tester.pumpAndSettle();
    expect(answer, isFalse);
    expect(find.byKey(const ValueKey('printer-ack-dialog')), findsNothing);

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('printer-ack-confirm')));
    await tester.pumpAndSettle();
    expect(answer, isTrue);
  });

  testWidgets('the acknowledgement dialog is Arabic when the app is', (tester) async {
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      home: Scaffold(
        body: Builder(
          builder: (context) => ElevatedButton(
            onPressed: () => showPrinterAckDialog(context, languageCode: 'ar'),
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.text('هل تحققت من الطابعة؟'), findsOneWidget);
    expect(find.text('تحققت من الطابعة'), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('printer-ack-cancel')));
    await tester.pumpAndSettle();
  });

  testWidgets('a final state on screen is not replaced by a later answer', (tester) async {
    final refresh = ValueNotifier<Map<String, dynamic>?>(null);
    addTearDown(refresh.dispose);
    var answer = _held();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Scaffold(
        body: UndoHoldCard(
          refreshOn: refresh,
          load: () async => answer,
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
        ),
      ),
    ));
    await tester.pump();
    answer = {'ok': true, 'state': 'CANCELLED', 'holdId': 'h1', 'remainingMs': 0};
    refresh.value = {'n': 1};
    await tester.pump();
    await tester.pump();
    expect(find.text('The job was cancelled'), findsOneWidget);
    for (final later in const ['DISPATCHED', 'UNKNOWN_HOLD']) {
      answer = {'ok': true, 'state': later, 'holdId': 'h1', 'remainingMs': 0};
      refresh.value = {'n': later};
      await tester.pump();
      await tester.pump();
      expect(find.text('The job was cancelled'), findsOneWidget, reason: later);
      expect(find.text('The job was sent'), findsNothing, reason: later);
    }
    await tester.pump(const Duration(seconds: 5));
  });
}

