// Row 8.56, screen half: the Word refusal does not call a macro-enabled document an old one.
//
// The clause below is what a .docm and a .dotx reach, because the host sends WORD_TEXT_UNREADABLE for any
// Word file whose text it could not read. It used to say "a legacy Word file cannot be read as text inside
// the app", so a person printing a macro-enabled document or a template was told the app had refused a
// format they never chose. The format they chose travels as the ext parameter and the sentence names it.
//
// What must turn this red: wording the clause as legacy again, or dropping the ext parameter so the
// sentence stops naming the format.
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

void main() {
  test('row8_56_a macro-enabled document is named as itself, not as an old Word file', () {
    final docm = OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {
      'ext': 'DOCM',
      'why': 'WORD_TEXT_UNREADABLE',
    })!;
    expect(
      docm,
      'No text could be extracted from the DOCM file: the text of this Word document could not be read inside the app, so nothing will print.',
    );
    expect(docm.contains('legacy'), isFalse, reason: 'a .docm is not a legacy format');

    final dotx = OfficeNoteText.forNote('ar', 'OFFICE_NOTE_NO_TEXT', const {
      'ext': 'DOTX',
      'why': 'WORD_TEXT_UNREADABLE',
    })!;
    expect(dotx.contains('DOTX'), isTrue, reason: 'the format the person chose is named');
    expect(dotx.contains('قديم'), isFalse, reason: 'a template is not an old DOC');
    expect(dotx.contains('{'), isFalse, reason: 'no parameter may be left unfilled');
  });
}
