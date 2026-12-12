import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';

/// A multi-document run that stops at a document the printer refused says why, and still says what the raw
/// reason used to carry.
///
/// Before this the confirm screen said "the job stopped at doc.pdf (printed 1 of 3)" and the reason - the
/// host's own "FAILED: IPP Print-Job failed: ... [class=..., ipp=1030:client-error-...]" - stayed in the log.
/// So the person learned the run stopped and not why, while the app held the printer's keyword.
///
/// Two things must survive the tidier wording: which document stopped and how many printed, because that is
/// what the raw string carried; and the acknowledgement, because this is the one path where a job can stop
/// part-way and paper may already have come out.
void main() {
  test('a refused document is named, counted and worded from the printer keyword', () {
    final line = jobStoppedRejectedText(
      'en',
      fileName: 'doc.pdf',
      keyword: 'client-error-document-format-not-supported',
      printed: 1,
      total: 3,
    );
    expect(line, contains('doc.pdf'));
    expect(line, contains('1 of 3 printed'));
    expect(line, contains('does not take this file format'));
    expect(line, contains('The documents after it were not sent'));
    // Not the host's transport dump, and not a claim that nothing was sent.
    expect(line, isNot(contains('IPP Print-Job failed')));
    expect(line, isNot(contains('ipp=')));
    expect(line, isNot(contains('FAILED:')));
  });

  test('the same line in the language on screen', () {
    final line = jobStoppedRejectedText(
      'ar',
      fileName: 'مستند.pdf',
      keyword: 'server-error-busy',
      printed: 0,
      total: 2,
    );
    expect(line, contains('مستند.pdf'));
    expect(line, contains('0 من 2'));
    expect(line, contains('مشغولة بمهمة أخرى'));
    expect(line, contains('لم تُرسل'));
  });

  test('a refusal with no keyword names the document and counts, and invents no reason', () {
    final line = jobStoppedRejectedText('en', fileName: 'doc.pdf', keyword: '', printed: 0, total: 1);
    expect(line, contains('doc.pdf'));
    expect(line, contains('0 of 1 printed'));
    expect(line, contains('The printer refused it'));
  });

  test('a keyword the table does not know is shown as the value the printer gave', () {
    final line = jobStoppedRejectedText(
        'en', fileName: 'doc.pdf', keyword: 'client-error-uri-access-error', printed: 0, total: 1);
    expect(line, contains('client-error-uri-access-error'));
  });
}
