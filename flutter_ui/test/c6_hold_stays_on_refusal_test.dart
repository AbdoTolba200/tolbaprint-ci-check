import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart' as pr;

/// C6: a send deferred because its job is still held. Two things must hold.
///
/// 1. The sentence is not an error and not a refusal: nothing was sent, nothing failed, and there is nothing for
///    the person to do - so it must not tell them to try again, and its code must not sit in the refusal table.
/// 2. A refused claim re-arms the hold instead of deleting it. Before this, a transient refusal destroyed the
///    record and left nothing to retry.
void main() {
  test('the deferred sentence says waiting, and never says try again', () {
    for (final lang in const ['en', 'ar']) {
      final s = pr.holdStillWaitingText(lang);
      expect(s.trim(), isNotEmpty);
      expect(s.toLowerCase(), isNot(contains('try again')));
      expect(s, isNot(contains('{')));
    }
    expect(pr.holdStillWaitingText('en').toLowerCase(), contains('still waiting'));
    expect(pr.holdStillWaitingText('ar'), contains('ما زالت في انتظار'));
  });

  test('the deferral has its own code, and it is not a refusal code', () {
    expect(pr.kHoldStillWaitingCode, 'HOLD_STILL_WAITING');
    expect(pr.notSentCodes, isNot(contains(pr.kHoldStillWaitingCode)));
  });

  test('a deferred send is worded as waiting, and not as a job that may have printed', () {
    // The defect this closes: the code was in no branch of printFailureWords, so a deferred held job fell
    // to the last branch - "it may have printed, check the printer" - which is false for a job the host
    // never sent. The negative half is the point: the fallback must not win.
    for (final lang in const ['en', 'ar']) {
      final words = pr.printFailureWords(lang, <String, Object?>{'error': pr.kHoldStillWaitingCode});
      expect(words.text, pr.holdStillWaitingText(lang));
      expect(words.mayHavePrinted, isFalse, reason: 'nothing left the app, so nothing may have printed');
      expect(words.needsPrinterAck, isFalse, reason: 'there is nothing for the person to check');
      expect(words.refusalDialogCode, isEmpty, reason: 'a deferral is not a refusal with a choice');
      // The negative half, compared against the branch that would have won: a code no branch knows
      // falls through to the last one, which says the job may have printed. The deferral must not be
      // that sentence. Comparing against printFailureWords itself rather than against a copy of its
      // wording means this stays true if that sentence is ever reworded.
      final fallback =
          pr.printFailureWords(lang, <String, Object?>{'error': 'A_CODE_NO_BRANCH_KNOWS'});
      expect(fallback.mayHavePrinted, isTrue, reason: 'this is the branch the deferral used to reach');
      expect(words.text, isNot(fallback.text));
    }
  });

  test('a refused claim re-arms the hold instead of ending it', () {
    final now = DateTime.utc(2026, 12, 11, 9);
    final hold = ArrivalHold(
      id: 'h1',
      condition: HoldCondition.network('Home'),
      createdAt: now,
    );
    expect(hold.onSignal(const HoldSignal.network('Home'), now), isTrue,
        reason: 'the condition was met, so a claim is made');
    expect(hold.claimRefused(now), isTrue);
    expect(hold.status, HoldStatus.refused);
    // The refusal withdraws the claim and puts the hold back to waiting: the person's instruction stands.
    expect(hold.rearm(now), isTrue);
    expect(hold.status, HoldStatus.waiting);
    // And a hold that was never refused is not touched by a re-arm.
    final fresh = ArrivalHold(id: 'h2', condition: HoldCondition.place('Office'), createdAt: now);
    expect(fresh.rearm(now), isFalse);
  });
}
