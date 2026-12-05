import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';

/// Row 33.3, model half only: the refusal the queue sends for PRIORITY, SCHEDULE or PAUSE reaches the view model
/// with its code and reason, and the text for it is the host's reason, never a generic failure.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
/// The screen half is not built: it is blocked until it is known whether any Dart screen renders queue rows.
void main() {
  Map<String, Object?> row({Object? refusals}) => {
        'jobId': 'j1',
        'printerId': 'p1',
        'printerName': 'Printer One',
        'state': 'QUEUED',
        'priority': 'NORMAL',
        if (refusals != null) 'unsupportedOperations': refusals,
      };

  test('a row carries the refusals the host sent, with code and reason', () {
    final r = QueueRowVm.fromMap(row(refusals: [
      {'operation': 'PAUSE', 'code': 'PAUSE_NOT_SUPPORTED', 'reason': 'This printer has no pause command.'},
      {'operation': 'PRIORITY', 'code': 'PRIORITY_NOT_SUPPORTED', 'reason': 'Jobs run in the order they arrive.'},
    ]));
    expect(r.refusals.length, 2);
    final pause = r.refusalFor('PAUSE')!;
    expect(pause.code, 'PAUSE_NOT_SUPPORTED');
    expect(pause.reason, 'This printer has no pause command.');
    expect(r.refusalFor('pause'), isNotNull, reason: 'operation lookup ignores case');
    expect(r.refusalFor('SCHEDULE'), isNull, reason: 'nothing refused for it means nothing to show');
  });

  test('a row with no unsupportedOperations has no refusals', () {
    expect(QueueRowVm.fromMap(row()).refusals, isEmpty);
    expect(QueueRowVm.fromMap(row(refusals: 'oops')).refusals, isEmpty);
  });

  test('a payload map carries the list under unsupportedOperations', () {
    final list = queueRefusalsFrom({
      'rows': <Object?>[],
      'unsupportedOperations': [
        {'operation': 'SCHEDULE', 'code': 'SCHEDULE_NOT_SUPPORTED', 'reason': 'Scheduled printing is not available.'},
      ],
    });
    expect(list.single.operation, 'SCHEDULE');
    expect(queueRefusalsFrom(null), isEmpty);
    expect(queueRefusalsFrom(7), isEmpty);
  });

  test('an entry that is not a map or names no operation is dropped', () {
    final list = queueRefusalsFrom([
      'PAUSE',
      {'code': 'X', 'reason': 'no operation named'},
      {'operation': '   ', 'reason': 'blank operation'},
      {'operation': 'PAUSE', 'code': 'PAUSE_NOT_SUPPORTED', 'reason': 'ok'},
    ]);
    expect(list.length, 1);
    expect(list.single.reason, 'ok');
  });

  test('the text is the host reason when there is one, in either language', () {
    const r = QueueRefusalVm(operation: 'PAUSE', code: 'C', reason: 'This printer has no pause command.');
    expect(queueRefusalText(r, 'en'), 'Pause: This printer has no pause command.');
    expect(queueRefusalText(r, 'ar'), 'الإيقاف المؤقت: This printer has no pause command.');
  });

  test('a refusal with no reason says only not supported, with the host code, never a generic failure', () {
    const r = QueueRefusalVm(operation: 'PRIORITY', code: 'PRIORITY_NOT_SUPPORTED');
    expect(queueRefusalText(r, 'en'), 'Priority: not supported (PRIORITY_NOT_SUPPORTED)');
    expect(queueRefusalText(r, 'ar'), 'الأولوية: غير مدعوم (PRIORITY_NOT_SUPPORTED)');
    final blank = queueRefusalsFrom([
      {'operation': 'PRIORITY', 'code': '', 'reason': '   '},
    ]).single;
    expect(blank.hasReason, isFalse);
    expect(queueRefusalText(blank, 'en'), 'Priority: not supported');
    expect(queueRefusalText(blank, 'en').toLowerCase(), isNot(contains('went wrong')));
  });

  test('a non-string reason is not turned into text', () {
    final r = queueRefusalsFrom([
      {'operation': 'SCHEDULE', 'code': 'S', 'reason': 42},
    ]).single;
    expect(r.hasReason, isFalse);
  });

  test('an unknown operation is shown under the name the host sent', () {
    const r = QueueRefusalVm(operation: 'REORDER', reason: 'Not available here.');
    expect(queueRefusalText(r, 'en'), 'REORDER: Not available here.');
  });

  test('when an operation is listed twice the entry with a reason wins', () {
    final list = queueRefusalsFrom([
      {'operation': 'PAUSE', 'code': 'A'},
      {'operation': 'PAUSE', 'code': 'B', 'reason': 'Real reason.'},
    ]);
    expect(refusalForOperation(list, 'PAUSE')!.reason, 'Real reason.');
  });
}
