import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart' as pr;

/// C6: a send deferred because its job is still held. Two things must hold.
///
/// 1. The sentence is not an error and not a refusal: nothing was sent, nothing failed, and there is nothing for
///    the person to do - so it must not tell them to try again, and its code must not sit in the refusal table.
/// 2. A refused claim keeps the hold instead of deleting it. Before this, a transient refusal destroyed the
///    record and left nothing to retry. 51.87: it keeps it as refused, not re-armed to waiting.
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
    // 51.87: the refusal withdraws the claim and the hold is KEPT - but it is not put back to "waiting",
    // which is the state that made a refused hold look like one whose condition had not happened yet.
    expect(hold.rearm(now), isFalse);
    expect(hold.status, HoldStatus.refused);
    expect(hold.isRefused, isTrue);
    // 51.87: the job was stopped when the device refused, so a later signal does not claim it again.
    expect(hold.onSignal(const HoldSignal.network('Home'), now.add(const Duration(minutes: 1))), isFalse);
    // And a hold that was never refused is not touched by a re-arm.
    final fresh = ArrivalHold(id: 'h2', condition: HoldCondition.place('Office'), createdAt: now);
    expect(fresh.rearm(now), isFalse);
  });
}
