import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_refusal.dart';

/// Row 8.53: the Office refusal is worded on the screen, from the key and the values the host sends.
///
/// The host builds the sentence in Arabic in OfficePrintPlan, and an English-language app showed that
/// Arabic paragraph when an Office send was refused. The host now sends the case as a key (noteKey)
/// with the values its sentence speaks (noteParams) on the error's details, and the table words it.
///
/// Written, not run here: no Dart toolchain in this lane. The unit test run is what proves it.
void main() {
  // 19.18: the code that really crosses is the bare family, not the extended one. OfficeRefused is a
  // PrintRefused whose reason has had its last segment cut (OfficePrintPlan.kt: reason.substringBeforeLast('_')),
  // so the host sends NO_EXTRACTOR_FOR and never NO_EXTRACTOR_FOR_DOC. The sentence comes from the key on
  // the details either way, which is exactly why this example has to be the shape the host sends: an
  // example built on a code nobody sends is a witness that would pass while the real one broke.
  PlatformException refused(String key, Map<String, String> params) => PlatformException(
        code: 'NO_EXTRACTOR_FOR',
        message: 'ARABIC-HOST-SENTENCE',
        details: {'noteKey': key, 'noteParams': params},
      );

  test('an English reader gets the English sentence, with the format named', () {
    final text = officeRefusalTextFromError('en', refused('OFFICE_NOTE_NO_EXTRACTOR', {'ext': 'DOC'}));
    expect(text, isNotNull);
    expect(text!.contains('DOC'), isTrue, reason: 'the format the person has in front of them');
    expect(text.contains('ARABIC-HOST-SENTENCE'), isFalse,
        reason: 'the host sentence must not survive the wording');
  });

  test('an Arabic reader gets the Arabic sentence', () {
    final text =
        officeRefusalTextFromError('ar', refused('OFFICE_NOTE_POLICY_REFUSES_TEXT', {'ext': 'XLSX'}));
    expect(text, isNotNull);
    expect(text!.contains('XLSX'), isTrue);
  });

  test('a host that names no key keeps its own words: null, never an invented sentence', () {
    expect(officeRefusalTextFromError('en', refused('', {})), isNull);
    expect(
      officeRefusalTextFromError(
          'en', PlatformException(code: 'NO_EXTRACTOR_FOR', message: 'x')),
      isNull,
    );
  });

  test('a key this table was not taught is null, not a token on the card', () {
    expect(officeRefusalTextFromError('en', refused('OFFICE_NOTE_UNKNOWN_CASE', {})), isNull);
  });

  test('an error that is not a bridge refusal is null', () {
    expect(officeRefusalTextFromError('en', StateError('nope')), isNull);
  });
}
