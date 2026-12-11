import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart' as vocab;
// Prefixed: print_refusal.dart has its own refusalText for its own dialog table, and the wording this
// file is about comes from refusal_vocabulary.dart. Only notSentText is wanted from the other library.
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart' as pr;

/// C2: the page-range refusal on the submit door. The host sends the key plus the facts its sentence
/// needs, and the app words it in the language on screen instead of showing the host's Arabic sentence
/// under an English prefix, or claiming the job may have printed when nothing was sent.
void main() {
  const params = {'pages': '4', 'requested': '5'};

  test('the key has wording in both languages', () {
    final row = vocab.kRefusalWording['PAGE_RANGE_OUT_OF_DOCUMENT'];
    expect(row, isNotNull);
    expect(row!['ar'], isNotEmpty);
    expect(row['en'], isNotEmpty);
  });

  test('the sentence names the page asked for and the pages the document has', () {
    final en = vocab.refusalText('en', 'PAGE_RANGE_OUT_OF_DOCUMENT', params: params);
    expect(en, contains('5'));
    expect(en, contains('4'));
    expect(en, isNot(contains('{')));
    final ar = vocab.refusalText('ar', 'PAGE_RANGE_OUT_OF_DOCUMENT', params: params);
    expect(ar, contains('5'));
    expect(ar, contains('4'));
    expect(ar, isNot(contains('{')));
    // The numbers are values the host reported, so they go in as isolated runs; without that the page
    // number paints reversed inside an Arabic line and every test above still passes.
    expect(ar, contains('\u20685\u2069'));
    expect(ar, contains('\u20684\u2069'));
  });

  test('a key this build has no words for still never reaches a person', () {
    // The guard that makes the row safe: if the host sends a code this build does not know, the screen
    // says a setting was refused rather than printing the token.
    expect(vocab.refusalText('en', 'PAGE_RANGE_OUT_OF_THIS_BUILD'),
        vocab.refusalFallback('en'));
  });

  test('the not-sent line says nothing was sent, and then why', () {
    expect(pr.notSentCodes, contains('JOB_SETTINGS_REFUSED'));
    // The host's message for this refusal is the bare key, which is what the screen reads the wording from.
    expect(vocab.refusalKeyIn('PAGE_RANGE_OUT_OF_DOCUMENT'), 'PAGE_RANGE_OUT_OF_DOCUMENT');
    final en = pr.notSentText('en', 'JOB_SETTINGS_REFUSED',
        hostMessage: 'PAGE_RANGE_OUT_OF_DOCUMENT', params: params);
    expect(en, startsWith('Nothing was sent to the printer.'));
    expect(en, contains('\u20685\u2069'));
    expect(en, isNot(contains('{')));
    expect(en, isNot(contains('could not confirm')));
    final ar = pr.notSentText('ar', 'JOB_SETTINGS_REFUSED',
        hostMessage: 'PAGE_RANGE_OUT_OF_DOCUMENT', params: params);
    expect(ar, startsWith('لم يُرسل شيء إلى الطابعة.'));
    expect(ar, contains('\u20685\u2069'));
  });

  test('the two refusals the parse has no sentence for are worded too, and neither blames the person', () {
    for (final key in const ['PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN', 'PAGE_RANGE_NAMES_NO_PAGE']) {
      final row = vocab.kRefusalWording[key];
      expect(row, isNotNull, reason: key);
      expect(row!['ar'], isNotEmpty, reason: key);
      expect(row['en'], isNotEmpty, reason: key);
    }
    final unknown = vocab.refusalText('en', 'PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN');
    expect(unknown, isNot(contains('{')));
    expect(unknown.toLowerCase(), contains('not known'));
    expect(unknown.toLowerCase(), isNot(contains('select')));
    final none = vocab.refusalText('en', 'PAGE_RANGE_NAMES_NO_PAGE', params: const {'pages': '4'});
    expect(none, contains('\u20684\u2069'));
    expect(none, isNot(contains('{')));
  });

  test('a render that wrote fewer pages than it copied is worded as nothing sent, not as may-have-printed', () {
    expect(pr.notSentCodes, contains('DOCUMENT_PAGES_MISSING'));
    final en = pr.notSentText('en', 'DOCUMENT_PAGES_MISSING');
    expect(en, startsWith('Nothing was sent to the printer.'));
    expect(en, contains('did not print'));
    // The host writes its own sentence in the device's language; the screen may be speaking the other one,
    // so the app's own table is what is read, exactly as it is for a job-settings key.
    final withHostSentence = pr.notSentText('en', 'DOCUMENT_PAGES_MISSING',
        hostMessage: 'لم يُطبع شيء: جُهّزت صفحتان من أربع صفحات من هذا المستند.');
    expect(withHostSentence, isNot(contains('جُهّزت')));
    expect(withHostSentence, contains('did not print'));
  });

  test('the two refusals the parse could not word before are worded, and neither shows a token', () {
    final format = vocab.refusalText('en', 'PAGE_RANGE_FORMAT_INVALID');
    expect(format, isNot(contains('{')));
    expect(format, contains('1-3'));
    final notANumber = vocab.refusalText('en', 'PAGE_RANGE_PAGE_NOT_A_NUMBER', params: const {'value': 'foo'});
    expect(notANumber, contains('\u2068foo\u2069'));
    expect(notANumber, isNot(contains('{')));
    final ar = vocab.refusalText('ar', 'PAGE_RANGE_PAGE_NOT_A_NUMBER', params: const {'value': 'foo'});
    expect(ar, contains('\u2068foo\u2069'));
  });
}
