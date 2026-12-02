import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_dialog.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/interrupted_send_strings.dart';

/// The rules this file exists for, in the order they matter:
///  R1  a count the record did not measure stays null and NEVER appears as 0.
///  R2  with no units the app says it cannot tell - the pre-34 sentences, unchanged.
///  R3  with units the sentence names what the record counts, and mentions no number
///      it does not have.
///  R4  pagesPrintedKnown=false is "no plan recorded", not "nothing printed".
///
/// Every expectation carries its own message: the first run of this file may be at
/// midnight on a machine nobody is watching, and the message is all anyone gets.

InterruptedSendVm _send({
  String key = 'k1',
  InterruptedSendState state = InterruptedSendState.resumableFromRecordedUnits,
  InterruptedSendStage stage = InterruptedSendStage.unknown,
  bool known = true,
  int? confirmed,
  int? uncertain,
  int? remaining,
  int? total,
}) =>
    InterruptedSendVm(
      submissionKey: key,
      printerId: 'p1',
      updatedAtMs: 1700000000000,
      state: state,
      stage: stage,
      pagesPrintedKnown: known,
      confirmedUnits: confirmed,
      uncertainUnits: uncertain,
      remainingUnits: remaining,
      totalUnits: total,
    );

String _why(InterruptedSendVm s) =>
    'state=${s.state.name} known=${s.pagesPrintedKnown} '
    'confirmed=${s.confirmedUnits} uncertain=${s.uncertainUnits} '
    'remaining=${s.remainingUnits}';

void main() {
  test('strings have both languages', () {
    for (final k in interruptedStringKeys) {
      expect(interruptedText('ar', k).isNotEmpty && interruptedText('en', k).isNotEmpty, isTrue, reason: k);
    }
  });

  test('parseResumePage accepts only whole pages in range', () {
    expect(parseResumePage('9', totalPages: 12), 9);
    expect(parseResumePage(' 3 '), 3);
    expect(parseResumePage('0'), isNull);
    expect(parseResumePage('-2'), isNull);
    expect(parseResumePage('abc'), isNull);
    expect(parseResumePage('13', totalPages: 12), isNull);
    expect(parseResumePage('13'), 13); // unknown total
  });

  test('listFromMap + latestFor: same printer, recent only, newest wins', () {
    final items = InterruptedSendVm.listFromMap({
      'ok': true,
      'items': [
        {'submissionKey': 'a', 'printerId': 'p1', 'updatedAtMs': 1000},
        {'submissionKey': 'b', 'printerId': 'p1', 'updatedAtMs': 5000},
        {'submissionKey': 'c', 'printerId': 'p2', 'updatedAtMs': 6000},
        {'submissionKey': '', 'printerId': 'p1', 'updatedAtMs': 7000},
        'junk',
      ],
    });
    expect(items.length, 3);
    expect(InterruptedSendVm.latestFor(items, printerId: 'p1', nowMs: 6000)?.submissionKey, 'b');
    expect(InterruptedSendVm.latestFor(items, printerId: 'p1', nowMs: 6000 + 10 * 60 * 1000), isNull);
    expect(InterruptedSendVm.latestFor(items, printerId: 'p3', nowMs: 6000), isNull);
    expect(InterruptedSendVm.listFromMap({'ok': false}), isEmpty);
    expect(InterruptedSendVm.listFromMap(null), isEmpty);
  });

  test('ResumePlanVm.fromMap', () {
    final ok = ResumePlanVm.fromMap({
      'ok': true,
      'capability': 'FROM_PAGE_POSSIBLE',
      'plan': {'type': 'pageRange', 'range': '9-12'},
    });
    expect(ok.canContinue && ok.hasRange, isTrue);
    expect(ok.range, '9-12');
    final none = ResumePlanVm.fromMap({'ok': true, 'capability': 'FROM_PAGE_POSSIBLE', 'plan': {'type': 'nothingLeft'}});
    expect(none.nothingLeft, isTrue);
    final only = ResumePlanVm.fromMap({'ok': true, 'capability': 'RESEND_ALL_ONLY', 'plan': {'type': 'unsupported'}});
    expect(only.canContinue, isFalse);
    expect(ResumePlanVm.fromMap({'ok': false}).canContinue, isFalse);
  });

  Future<InterruptedChoice?> open(WidgetTester tester, {required bool canContinue}) async {
    InterruptedChoice? result;
    var done = false;
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      home: Builder(
        builder: (ctx) => Scaffold(
          body: TextButton(
            onPressed: () async {
              result = await showInterruptedSendDialog(ctx, canContinue: canContinue, totalPages: 12);
              done = true;
            },
            child: const Text('open'),
          ),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsOneWidget);
    return Future.value(null).then((_) => done ? result : null);
  }

  testWidgets('PDF: continue needs a valid page and returns it', (tester) async {
    await open(tester, canContinue: true);
    final cont = find.byKey(const ValueKey('interrupted-continue'));
    expect(tester.widget<FilledButton>(cont).onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('interrupted-page')), '99');
    await tester.pump();
    expect(find.text('Not a valid page number'), findsOneWidget);
    expect(tester.widget<FilledButton>(cont).onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('interrupted-page')), '9');
    await tester.pump();
    expect(tester.widget<FilledButton>(cont).onPressed, isNotNull);
    expect(find.text('Continue from page 9'), findsOneWidget);
    await tester.tap(cont);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsNothing);
  });

  testWidgets('non-PDF: only resend-all, with the honest PDF-only note', (tester) async {
    await open(tester, canContinue: false);
    expect(find.byKey(const ValueKey('interrupted-continue')), findsNothing);
    expect(find.byKey(const ValueKey('interrupted-page')), findsNothing);
    expect(find.textContaining('PDF files only'), findsOneWidget);
    expect(find.byKey(const ValueKey('interrupted-resend')), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey('interrupted-cancel')));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsNothing);
  });

  group('the reply', () {
    test('a reply that is not a reply is an empty report, not an error', () {
      expect(InterruptedSendsReport.fromMap(null).items, isEmpty);
      expect(InterruptedSendsReport.fromMap({'ok': false}).items, isEmpty);
      expect(InterruptedSendsReport.fromMap({'ok': true}).items, isEmpty);
    });

    test('the counts are read, and stay null when the engine did not send them', () {
      final withCounts = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': const [],
        'needsAttentionCount': 2,
        'unmeasuredCount': 0,
      });
      expect(withCounts.needsAttentionCount, 2);
      expect(withCounts.unmeasuredCount, 0,
          reason: 'an explicit 0 from the engine is a real count and must survive');

      final withoutCounts = InterruptedSendsReport.fromMap({'ok': true, 'items': const []});
      expect(withoutCounts.needsAttentionCount, isNull,
          reason: 'a count nobody measured must be null, not 0');
      expect(withoutCounts.unmeasuredCount, isNull,
          reason: 'a count nobody measured must be null, not 0');
    });

    test('an item carries its units, and a missing one stays null', () {
      final report = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': [
          {
            'submissionKey': 'k1',
            'printerId': 'p1',
            'attempt': 2,
            'updatedAtMs': 1700000000000,
            'detail': 'host words',
            'state': 'UNCERTAIN_UNITS_ON_PAPER',
            'pagesPrintedKnown': true,
            'confirmedUnits': 3,
            'uncertainUnits': 2,
            'remainingUnits': 1,
            'totalUnits': 6,
            'interruptedAtPage': null,
          },
        ],
      });
      final s = report.items.single;
      expect(s.attempt, 2);
      expect(s.state, InterruptedSendState.uncertainUnitsOnPaper);
      expect(s.confirmedUnits, 3, reason: _why(s));
      expect(s.uncertainUnits, 2, reason: _why(s));
      expect(s.remainingUnits, 1, reason: _why(s));
      expect(s.totalUnits, 6, reason: _why(s));
      expect(s.interruptedAtPage, isNull,
          reason: 'the engine never derives a page number from unit counts');
      expect(s.hasUnits, isTrue);
    });

    test('a short item has no units and no invented numbers', () {
      final s = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': [
          {'submissionKey': 'k2', 'printerId': 'p1', 'updatedAtMs': 1700000000000},
        ],
      }).items.single;
      expect(s.confirmedUnits, isNull, reason: _why(s));
      expect(s.uncertainUnits, isNull, reason: _why(s));
      expect(s.remainingUnits, isNull, reason: _why(s));
      expect(s.totalUnits, isNull, reason: _why(s));
      expect(s.hasUnits, isFalse, reason: 'nothing was measured, so nothing may be claimed');
      expect(s.state, InterruptedSendState.unknown,
          reason: 'no state sent is the absence of a verdict, not a verdict');
    });

    test('an unrecognised state is unknown, never a guessed bucket', () {
      expect(InterruptedSendState.fromWire('SOMETHING_NEW'), InterruptedSendState.unknown);
      expect(InterruptedSendState.fromWire(null), InterruptedSendState.unknown);
      expect(InterruptedSendState.fromWire(' terminal '), InterruptedSendState.terminal);
    });

    test('an item with no key is dropped, as before', () {
      final report = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': [
          {'printerId': 'p1'},
          {'submissionKey': 'k3', 'printerId': 'p1', 'updatedAtMs': 1},
        ],
      });
      expect(report.items.length, 1);
      expect(report.items.single.submissionKey, 'k3');
    });
  });

  group('the copy', () {
    test('no units: the app still says it cannot tell (both languages)', () {
      final s = _send(known: false);
      for (final lang in ['ar', 'en']) {
        final body = interruptedBody(s, lang);
        expect(body, interruptedText(lang, 'body'),
            reason: 'without units the pre-34 sentence must be returned unchanged '
                '($lang, ${_why(s)})');
        expect(body.contains('0'), isFalse,
            reason: 'a missing count must never appear as 0 ($lang)');
        expect(interruptedTitle(s, lang), interruptedText(lang, 'title'),
            reason: 'without units the title must not claim to know ($lang)');
      }
    });

    test('confirmed and remaining: the sentence names both, and nothing else', () {
      final s = _send(confirmed: 3, remaining: 4, total: 7);
      final en = interruptedBody(s, 'en');
      expect(en, 'The record counts 3 done and 4 still to send.',
          reason: 'expected the two-number sentence, got "$en" (${_why(s)})');
      final ar = interruptedBody(s, 'ar');
      expect(ar.contains('3'), isTrue, reason: 'Arabic sentence lost the confirmed count: "$ar"');
      expect(ar.contains('4'), isTrue, reason: 'Arabic sentence lost the remaining count: "$ar"');
      expect(RegExp(r'[\u0600-\u06FF]').hasMatch(ar), isTrue,
          reason: 'Arabic body is not Arabic: "$ar"');
      expect(ar.contains('@'), isFalse, reason: 'an unfilled placeholder reached the user: "$ar"');
    });

    test('units that may be on paper are named only when there are any', () {
      final withUncertain = _send(confirmed: 3, uncertain: 2, remaining: 1);
      expect(interruptedBody(withUncertain, 'en'),
          'The record counts 3 done, 1 still to send, and 2 that may also have printed.',
          reason: _why(withUncertain));

      final zeroUncertain = _send(confirmed: 3, uncertain: 0, remaining: 1);
      expect(interruptedBody(zeroUncertain, 'en'),
          'The record counts 3 done and 1 still to send.',
          reason: 'zero uncertain units must not add a clause about them (${_why(zeroUncertain)})');
    });

    test('uncertain only: no confirmed count is claimed', () {
      final s = _send(state: InterruptedSendState.uncertainUnitsOnPaper, uncertain: 2);
      final en = interruptedBody(s, 'en');
      expect(en, contains('2'), reason: _why(s));
      expect(en.contains('0'), isFalse,
          reason: 'no confirmed count exists, so no zero may be printed: "$en"');
      expect(en.contains('confirm'), isTrue,
          reason: 'the sentence must say the record does not confirm anything: "$en"');
    });

    test('no progress recorded says so, without numbers', () {
      final s = _send(state: InterruptedSendState.noProgressRecorded);
      final en = interruptedBody(s, 'en');
      expect(en, interruptedText('en', 'bodyNoProgress'), reason: _why(s));
      expect(RegExp(r'\d').hasMatch(en), isFalse,
          reason: 'this sentence must not carry a number it does not have: "$en"');
    });

    test('a terminal send with no units keeps the general body, not the no-progress one', () {
      final s = _send(state: InterruptedSendState.terminal);
      expect(interruptedBody(s, 'en'), interruptedText('en', 'body'),
          reason: 'TERMINAL with no plan is not NO_PROGRESS_RECORDED, so the no-progress '
              'sentence must not be borrowed for it (${_why(s)})');
    });

    test('TERMINAL says the send is over and does not claim anything printed', () {
      final s = _send(state: InterruptedSendState.terminal, confirmed: 0, remaining: 6);
      expect(interruptedTitle(s, 'en'), 'The record has already closed this send',
          reason: 'TERMINAL covers COMPLETED and FAILED, so the title may say the record '
              'closed the send and must not name either outcome');
      final body = interruptedBody(s, 'en');
      expect(body.contains('finish'), isFalse,
          reason: 'the body must not claim the job finished: "$body"');
      expect(body.contains('0'), isTrue,
          reason: 'a measured zero is a real count and must be shown: "$body"');
    });

    test('units in a combination no sentence covers falls back to not knowing', () {
      final s = _send(confirmed: 3); // remaining missing
      final en = interruptedBody(s, 'en');
      expect(en, interruptedText('en', 'body'),
          reason: 'with no sentence that fits, the app says it cannot tell rather than '
              'printing half a sentence: "$en" (${_why(s)})');
    });

    test('the evidence hint exists in both languages and names the printer', () {
      for (final lang in ['ar', 'en']) {
        final hint = interruptedEvidenceHint(lang);
        expect(hint.trim(), isNotEmpty);
        expect(hint.contains('@'), isFalse);
      }
      expect(interruptedEvidenceHint('en').toLowerCase(), contains('printer'));
    });

    test('every new sentence is filled in both languages, no placeholders left', () {
      final cases = <InterruptedSendVm>[
        _send(confirmed: 3, remaining: 4),
        _send(confirmed: 3, uncertain: 2, remaining: 1),
        _send(state: InterruptedSendState.uncertainUnitsOnPaper, uncertain: 2),
        _send(state: InterruptedSendState.noProgressRecorded),
        _send(state: InterruptedSendState.terminal, confirmed: 0, remaining: 6),
      ];
      for (final s in cases) {
        for (final lang in ['ar', 'en']) {
          final body = interruptedBody(s, lang);
          expect(body.contains('@'), isFalse,
              reason: 'placeholder left in $lang for ${_why(s)}: "$body"');
          expect(body.trim(), isNotEmpty);
        }
      }
    });
  });

  group('the stage, read only inside TERMINAL', () {
    test('the stage names arrive as themselves, and anything else is unknown', () {
      expect(InterruptedSendStage.fromWire('COMPLETED'), InterruptedSendStage.completed);
      expect(InterruptedSendStage.fromWire('FAILED'), InterruptedSendStage.failed);
      expect(InterruptedSendStage.fromWire('SENDING'), InterruptedSendStage.sending);
      expect(InterruptedSendStage.fromWire('INTERRUPTED_UNCERTAIN'),
          InterruptedSendStage.interruptedUncertain);
      expect(InterruptedSendStage.fromWire(' failed '), InterruptedSendStage.failed);
      expect(InterruptedSendStage.fromWire(null), InterruptedSendStage.unknown,
          reason: 'a bridge that sends no stage must not be read as any stage');
      expect(InterruptedSendStage.fromWire('PARTIAL'), InterruptedSendStage.unknown,
          reason: 'a stage this build does not know is the absence of a stage, not a guess');
    });

    test('an item carries its stage, and a missing one stays unknown', () {
      final withStage = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': [
          {'submissionKey': 'k1', 'printerId': 'p1', 'state': 'TERMINAL', 'stage': 'COMPLETED'},
        ],
      }).items.single;
      expect(withStage.state, InterruptedSendState.terminal);
      expect(withStage.stage, InterruptedSendStage.completed);

      final without = InterruptedSendsReport.fromMap({
        'ok': true,
        'items': [
          {'submissionKey': 'k2', 'printerId': 'p1', 'state': 'TERMINAL'},
        ],
      }).items.single;
      expect(without.stage, InterruptedSendStage.unknown,
          reason: 'the state arrived and the stage did not: the title must fall back, not guess');
    });

    test('TERMINAL says which of the two it was, in both languages, and claims no print', () {
      final cases = <MapEntry<InterruptedSendStage, String>>[
        const MapEntry(InterruptedSendStage.completed, 'titleTerminalCompleted'),
        const MapEntry(InterruptedSendStage.failed, 'titleTerminalFailed'),
      ];
      for (final c in cases) {
        final s = _send(
            state: InterruptedSendState.terminal, stage: c.key, confirmed: 0, remaining: 6);
        for (final lang in ['ar', 'en']) {
          final title = interruptedTitle(s, lang);
          expect(title, interruptedText(lang, c.value),
              reason: 'TERMINAL with stage ${c.key.name} must use its own sentence ($lang)');
          expect(title.contains('@'), isFalse, reason: 'placeholder left in "$title"');
          expect(title.toLowerCase().contains('printed'), isFalse,
              reason: 'a stage is the record\'s own note, not proof that paper came out: "$title"');
          expect(RegExp(r'[\u0600-\u06FF]').hasMatch(title), lang == 'ar',
              reason: 'title is not in the language asked for ($lang): "$title"');
        }
      }
    });

    test('TERMINAL with an absent, unknown or non-terminal stage keeps the neutral title', () {
      final stages = <InterruptedSendStage>[
        InterruptedSendStage.unknown,
        InterruptedSendStage.sending,
        InterruptedSendStage.interruptedUncertain,
      ];
      for (final stage in stages) {
        final s = _send(
            state: InterruptedSendState.terminal, stage: stage, confirmed: 0, remaining: 6);
        expect(interruptedTitle(s, 'en'), interruptedText('en', 'titleTerminal'),
            reason: 'stage ${stage.name} cannot say which outcome it was, so the neutral title '
                'must stand rather than guessing completed or failed');
      }
    });

    test('state is read before stage: a terminal stage outside TERMINAL says nothing', () {
      final s = _send(
        state: InterruptedSendState.resumableFromRecordedUnits,
        stage: InterruptedSendStage.completed,
        confirmed: 3,
        remaining: 4,
      );
      expect(interruptedTitle(s, 'en'), interruptedText('en', 'titleStopped'),
          reason: 'a job that never reached a terminal state still carries a live stage; the '
              'state decides which sentence family is used, and the stage is read only inside '
              'TERMINAL (${_why(s)})');
    });
  });

  // The branch nobody had read: the dialog itself, with and without a record. The
  // selector tests above prove the sentences; this proves the dialog shows the one it is
  // given and keeps the old copy when it is given nothing.
  testWidgets('the dialog shows what the record counts, and the old copy without one',
      (tester) async {
    Future<void> openWith(InterruptedSendVm? send) async {
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        home: Builder(
          builder: (ctx) => Scaffold(
            body: TextButton(
              onPressed: () =>
                  showInterruptedSendDialog(ctx, canContinue: true, totalPages: 12, send: send),
              child: const Text('open'),
            ),
          ),
        ),
      ));
      await tester.tap(find.text('open'));
      await tester.pumpAndSettle();
      expect(find.byKey(const ValueKey('interrupted-send-dialog')), findsOneWidget,
          reason: 'the dialog did not open for send=$send');
    }

    await openWith(_send(confirmed: 3, remaining: 4, total: 7));
    expect(find.text('The record counts 3 done and 4 still to send.'), findsOneWidget,
        reason: 'with units the dialog must show the sentence the record supports');
    expect(find.text('We cannot tell whether printing finished'), findsNothing,
        reason: 'with units the dialog must not still claim it cannot tell');

    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pumpAndSettle();

    await openWith(null);
    expect(find.text('We cannot tell whether printing finished'), findsOneWidget,
        reason: 'without a record the title must be exactly the pre-34 sentence');
    expect(find.textContaining('The app does not know how many pages printed'), findsOneWidget,
        reason: 'without a record the body must be exactly the pre-34 sentence');
    expect(find.byKey(const ValueKey('interrupted-continue')), findsOneWidget,
        reason: 'the record must not remove a choice the engine allowed');
  });
}
