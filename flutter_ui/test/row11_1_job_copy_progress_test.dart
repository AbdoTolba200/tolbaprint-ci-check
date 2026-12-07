import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';

/// 11.1: the job details screen reads the per-copy progress lines the host sends in the same
/// response as the job-level lines.
///
/// Before this, the host sent per-copy send state under "copyLines" and no Dart file read it at all,
/// and the printer's per-page confirmation was not in the payload either. The screen drew one list
/// and the per-copy truth never reached a user.
///
/// The second test is the one that matters as much as the first: a job with no journal record must
/// draw nothing, because a row of zeros would read as "this copy printed nothing" when the truth is
/// that nobody knows.
void main() {
  test('Row11_1CopyProgressLinesComeFromTheSameJobDetailsResponse', () {
    final lines = jobCopyProgressLinesFrom(<String, dynamic>{
      'ok': true,
      'lines': [
        {'label': 'اسم المستند', 'value': 'report.pdf', 'recorded': true},
      ],
      'copyProgressLines': [
        {'label': 'النسخة 1 من 3', 'value': 'اكتملت: 5 صفحة مؤكدة', 'recorded': true},
        {'label': 'النسخة 3 من 3', 'value': 'توقفت عند الصفحة 4 من 5؛ 3 صفحة مؤكدة و1 قد تكون خرجت ولم تتأكد', 'recorded': true},
      ],
    });
    expect(lines.length, 2);
    expect(lines.first.label, 'النسخة 1 من 3');
    expect(lines.last.recorded, isTrue);
    expect(lines.last.value.contains('4'), isTrue);
  });

  test('Row11_1NoJournalRecordDrawsNothingRatherThanZeros', () {
    expect(jobCopyProgressLinesFrom(<String, dynamic>{'ok': true, 'lines': []}), isEmpty);
    expect(jobCopyProgressLinesFrom(null), isEmpty);
    expect(jobCopyProgressLinesFrom(<String, dynamic>{'copyProgressLines': 'nonsense'}), isEmpty);
  });
}
