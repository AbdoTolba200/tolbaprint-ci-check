import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_strings.dart';

/// Row 51.123: a Print-Job the printer refused must be worded as a refusal, and must name the reason the printer gave.
///
/// The defect this file is about: the printer answered "client-error-document-format-not-supported", the host
/// threw a plain exception, the bridge had no branch for it, and the confirm screen said "the app could not
/// confirm that this job was sent, check the printer before sending again" - the sentence for a job whose fate
/// is unknown. The person was sent to look at a printer that had already said what was wrong.
///
/// Both directions, because the fix must not buy the refusal by turning every unknown failure into a confident
/// one: a failure that names no code still says unconfirmed and still asks about the printer.
void main() {
  PlatformException rejected({
    String keyword = 'client-error-document-format-not-supported',
    bool? beforePrint = true,
  }) =>
      PlatformException(
        code: printerRejectedCode,
        message: 'IPP Print-Job failed: refused [class=PRINTER_REJECTED, http=200, '
            'ipp=1030:$keyword, outcome=failed]',
        details: <String, dynamic>{
          'ippKeyword': keyword,
          'ippStatus': 0x040A,
          if (beforePrint != null) 'rejectedBeforePrint': beforePrint,
        },
      );

  test('a refused job names the printer reason and does not say the outcome is unconfirmed', () {
    final words = printFailureWords('en', rejected());
    expect(words.text, contains('refused the job'));
    expect(words.text, contains('does not take this file format'));
    expect(words.text, contains('Nothing was printed'));
    expect(words.text, isNot(contains('could not confirm')));
    // The printer refused the request itself: nothing printed, so nothing to ask about.
    expect(words.mayHavePrinted, isFalse);
    expect(words.needsPrinterAck, isFalse);
  });

  test('the same refusal is worded in the language on screen', () {
    final words = printFailureWords('ar', rejected());
    expect(words.text, contains('رفضت الطابعة المهمة'));
    expect(words.text, contains('لا تقبل صيغة هذا الملف'));
    expect(words.text, contains('لم تُطبع أي صفحة'));
    expect(words.text, isNot(contains('تعذّر على التطبيق التأكد')));
    expect(words.mayHavePrinted, isFalse);
  });

  test('a server error keeps the acknowledgement, because paper may have moved', () {
    final words = printFailureWords('en', rejected(keyword: 'server-error-busy', beforePrint: false));
    expect(words.text, contains('busy with another job'));
    expect(words.text, contains('Pages may already have come out'));
    expect(words.mayHavePrinted, isTrue);
    expect(words.needsPrinterAck, isTrue);
  });

  test('a keyword the table does not know is shown as the value the printer gave', () {
    final words = printFailureWords('en', rejected(keyword: 'client-error-uri-access-error'));
    expect(words.text, contains('client-error-uri-access-error'));
    expect(words.mayHavePrinted, isFalse);
  });

  test('a refusal with no keyword still says the printer refused, and invents no reason', () {
    final words = printFailureWords(
        'en', PlatformException(code: printerRejectedCode, message: 'IPP Print-Job failed: refused'));
    expect(words.text, contains('refused the job'));
    expect(words.text, isNot(contains('could not confirm')));
    // No keyword means no family, so nothing here proves the job did not print.
    expect(words.mayHavePrinted, isTrue);
    expect(words.needsPrinterAck, isTrue);
  });

  test('a failure with no recognised code still says unconfirmed and asks about the printer', () {
    final words = printFailureWords(
        'en', PlatformException(code: 'flutter_bridge_error', message: 'socket closed'));
    expect(words.text, undoHoldText('en', 'submitUnconfirmed'));
    expect(words.mayHavePrinted, isTrue);
    expect(words.needsPrinterAck, isTrue);
  });

  test('the same refusal worded from a result map, not only from a thrown error', () {
    final words = printFailureWords('en', <String, dynamic>{
      'submitted': false,
      'error': printerRejectedCode,
      'message': 'IPP Print-Job failed',
      'ippKeyword': 'client-error-document-format-not-supported',
      'rejectedBeforePrint': true,
    });
    expect(words.text, contains('does not take this file format'));
    expect(words.mayHavePrinted, isFalse);
  });
}
