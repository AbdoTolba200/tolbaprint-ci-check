import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart' as pr;

/// C4: the submit door that had nothing to send. The host sends NO_DOCUMENT_TO_SEND, and the screen must say
/// nothing was sent. Before this code existed the host sent a sentence under the generic bridge code, and the
/// confirm screen worded that as "the job may have printed" for a job that never existed.
void main() {
  test('the code is claimed as not sent, so the may-have-printed line never runs', () {
    expect(pr.notSentCodes, contains('NO_DOCUMENT_TO_SEND'));
  });

  test('the line says nothing was sent, then why, in both languages', () {
    final en = pr.notSentText('en', 'NO_DOCUMENT_TO_SEND');
    expect(en, startsWith('Nothing was sent to the printer.'));
    expect(en, contains('No document was ready to send'));
    expect(en, isNot(contains('could not confirm')));
    expect(en, isNot(contains('NO_DOCUMENT_TO_SEND')));

    final ar = pr.notSentText('ar', 'NO_DOCUMENT_TO_SEND');
    expect(ar, startsWith('لم يُرسل شيء إلى الطابعة.'));
    expect(ar, contains('لم يكن هناك مستند جاهز للإرسال'));
    expect(ar, isNot(contains('NO_DOCUMENT_TO_SEND')));
    // No number in the sentence: a bare count would need its own direction run, and this sentence has none
    // to isolate.
    expect(ar.contains(RegExp(r'[0-9]')), isFalse);
  });

  test('driven the way the screen drives it, the code arrives as a refusal and not a print claim', () {
    // The defect was not the wording of the sentence, it was which line ran: the sentence reached the screen
    // under the generic bridge code and the screen's default branch claimed the job may have printed. So this
    // goes in through printFailureWords with the code in the message, as the host sends it, and pins the two
    // flags the confirm screen reads. Drop the code from _knownCodes or from notSentCodes and this goes red
    // with mayHavePrinted true - which is the wrong sentence for a job that never existed.
    final words = pr.printFailureWords(
      'en',
      PlatformException(code: 'flutter_bridge_error', message: 'NO_DOCUMENT_TO_SEND'),
    );
    expect(words.mayHavePrinted, isFalse);
    expect(words.needsPrinterAck, isFalse);
    expect(words.text, contains('Nothing was sent to the printer.'));
    expect(words.text, contains('No document was ready to send'));
  });
}
