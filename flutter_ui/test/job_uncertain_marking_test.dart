import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_result_presentation.dart';

/// Spec 50.65: «تمييز واضح للمهام غير المؤكدة بعلامة وشرح مختصر، بدل عرضها كنجاح أو كفشل».
///
/// What this asserts: the host's UNKNOWN status is recognised as the unconfirmed state, it carries its own words rather
/// than the raw token, it explains itself, and it counts as finished rather than as work in progress. Remove the
/// 'unknown' entry from jobStatusIsTerminal and the last test fails by name.
void main() {
  test('the host UNKNOWN status is the unconfirmed state, and nothing else is', () {
    expect(jobStatusIsUncertain('unknown'), isTrue);
    expect(jobStatusIsUncertain('UNKNOWN'), isTrue);
    expect(jobStatusIsUncertain('failed'), isFalse);
    expect(jobStatusIsUncertain('completed'), isFalse);
  });

  test('it carries its own words, not the raw token', () {
    expect(jobUncertainLabel('ar'), 'النتيجة غير مؤكدة');
    expect(jobUncertainLabel('en'), isNot('unknown'));
    expect(jobUncertainLabel('en').toLowerCase(), isNot(contains('unknown')));
  });

  test('it explains itself in both languages', () {
    expect(jobUncertainExplanation('ar'), contains('لم تؤكد'));
    expect(jobUncertainExplanation('en'), contains('never confirmed'));
  });

  test('an unconfirmed job is finished, not running', () {
    expect(jobStatusIsTerminal('unknown'), isTrue);
    expect(jobStatusIsTerminal('printing'), isFalse);
    expect(jobStatusIsTerminal('completed'), isTrue);
  });
}
