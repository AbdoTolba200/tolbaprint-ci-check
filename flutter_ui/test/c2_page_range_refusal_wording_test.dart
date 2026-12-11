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
}
