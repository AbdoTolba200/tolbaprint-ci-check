import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// 50.36: a job that is held appears in the queue as held, and the line says why it waits in the
/// language the reader has on screen.
///
/// The host stores the reason and hands it back verbatim, so the panel records a code for the
/// person's own hold. A line built from a translated label would come back in the language it was
/// written in, and the label plus the label reads as nothing at all.
String _plain(String text) =>
    text.replaceAll(RegExp('[\u2066-\u2069\u200e\u200f]'), '');

void main() {
  test('the person\'s own hold reads as one line in English', () {
    expect(_plain(queueHoldLine('en', queueHoldReasonUser)), 'Held by you');
  });

  test('the person\'s own hold reads as one line in Arabic', () {
    expect(_plain(queueHoldLine('ar', queueHoldReasonUser)), 'أوقفتها بنفسك');
  });

  test('a hold the host recorded with no reason still says the job is held', () {
    expect(_plain(queueHoldLine('en', null)), 'Held by you');
    expect(_plain(queueHoldLine('en', '   ')), 'Held by you');
  });

  test('a reason the host recorded for something else is shown after the label', () {
    expect(_plain(queueHoldLine('en', 'Waiting for paper')), 'Held by you: Waiting for paper');
    expect(_plain(queueHoldLine('en', 'CONDITION_NETWORK')), 'Held by you: CONDITION_NETWORK');
  });
}
