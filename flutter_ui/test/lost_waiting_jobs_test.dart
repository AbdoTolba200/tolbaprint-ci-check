import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/interrupted_send.dart';
import 'package:tolbaprint_flutter_ui/src/models/lost_waiting_jobs.dart';

void main() {
  test('listFromMap parses items, skips junk, empty on failure', () {
    final jobs = LostWaitingJobVm.listFromMap({
      'ok': true,
      'items': [
        {'id': 'j1', 'submissionKey': 'k', 'printerId': 'p1', 'kind': 'PDF', 'enqueuedAt': 1},
        {'id': ''},
        'x',
      ],
    });
    expect(jobs.length, 1);
    expect(jobs.first.printerId, 'p1');
    expect(LostWaitingJobVm.listFromMap({'ok': false}), isEmpty);
    expect(LostWaitingJobVm.listFromMap(null), isEmpty);
    expect(LostWaitingJobVm.listFromMap({'ok': true}), isEmpty);
  });

  test('message states count, not sent, no duplicate risk (en)', () {
    final one = lostWaitingJobsMessage('en', 1);
    expect(one, startsWith('1 print was waiting'));
    expect(one, contains('no risk of a duplicate'));
    final many = lostWaitingJobsMessage('en', 3);
    expect(many, startsWith('3 prints were waiting'));
  });

  test('message has Arabic with the count', () {
    final ar = lostWaitingJobsMessage('ar', 2);
    expect(ar, contains('2'));
    expect(ar, contains('لم تُرسل'));
    expect(lostWaitingJobsDismissLabel('ar'), isNotEmpty);
  });

  test('engine error code constant is stable', () {
    expect(kInterruptedSendDecisionRequired, 'INTERRUPTED_SEND_DECISION_REQUIRED');
  });
}
