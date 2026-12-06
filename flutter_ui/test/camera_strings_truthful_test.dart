import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/screens/camera_strings.dart';

/// The camera copy must not tell the user a feature is missing when it is there.
/// Two strings did: the hint under the Diagnostics button said reading the text
/// was not built, and the raw-text note said matching it to an explanation was
/// not built. Both features exist (the on-device reader, and the row 52.4 table
/// behind the fault panel), so the words were false before the user pressed
/// anything. This holds the copy to the two facts that make it true: what the
/// button will do, and why one read is shown as text only.
void main() {
  const languages = ['ar', 'en'];
  const keys = ['readScreenHint', 'textOnlyNote'];

  test('no camera string claims the feature is not built', () {
    for (final lang in languages) {
      for (final key in keys) {
        final text = cameraText(lang, key);
        expect(text.toLowerCase(), isNot(contains('not built')), reason: '$key ($lang)');
        expect(text, isNot(contains('لم تُبن')), reason: '$key ($lang)');
        expect(text, isNot(contains('لم يُبن')), reason: '$key ($lang)');
      }
    }
  });

  test('the entry hint says what the button does: crop the screen area, then read the text off it', () {
    expect(cameraText('en', 'readScreenHint').toLowerCase(), allOf(contains('crop'), contains('read')));
    expect(cameraText('ar', 'readScreenHint'), allOf(contains('تُقتطع'), contains('يقرأ')));
  });

  test('the text-only note gives that read\'s own reason: it carried no per-line confidence', () {
    expect(cameraText('en', 'textOnlyNote').toLowerCase(), contains('confidence'));
    expect(cameraText('ar', 'textOnlyNote'), contains('ثقة'));
  });
}
