import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

/// 50.85: the Office note the host NAMES, worded by the app.
///
/// The host sends `noteKey` and `noteParams` beside its sentence. This file witnesses the key path: every
/// key the host can send is worded in both languages, the extension parameter is interpolated, an unknown
/// key answers null instead of printing the token, and [OfficeNoteText.resolve] applies one order - key,
/// then route, then the host's own sentence - so no screen has to know it.
///
/// The mutation that must make these fail: deleting the key branch from resolve (the key tests then find the
/// route sentence or the host's Arabic), or returning the template with its braces intact.
void main() {
  const keys = <String>[
    'OFFICE_NOTE_NATIVE',
    'OFFICE_NOTE_TEXT',
    'OFFICE_NOTE_TEXT_ASK',
    'OFFICE_NOTE_NO_EXTRACTOR',
    'OFFICE_NOTE_POLICY_REFUSES_TEXT',
    'OFFICE_NOTE_TEXT_NOT_APPROVED',
    'OFFICE_NOTE_NO_TEXT',
    // The converted route and a conversion that produced no PDF: the host sends both, so the table
    // words both. Added with the converted-path patch; the equality below is unchanged.
    'OFFICE_NOTE_CONVERTED',
    'OFFICE_NOTE_CONVERSION_FAILED',
  ];

  test('the table words exactly the keys the host can send', () {
    expect(OfficeNoteText.keys, keys.toSet(),
        reason: 'a key the host sends and the table does not word reaches the screen as a token');
  });

  test('every key is worded in Arabic and in English', () {
    for (final key in keys) {
      final ar = OfficeNoteText.forNote('ar', key, {'ext': 'DOCX'});
      final en = OfficeNoteText.forNote('en', key, {'ext': 'DOCX'});
      expect(ar, isNotNull, reason: 'no Arabic sentence for $key');
      expect(en, isNotNull, reason: 'no English sentence for $key');
      expect(ar, isNot(en), reason: '$key is not translated: both languages are the same string');
      expect(ar, isNot(contains('{')), reason: '$key left a placeholder in the Arabic sentence');
      expect(en, isNot(contains('{')), reason: '$key left a placeholder in the English sentence');
    }
  });

  test('a refusal names the format the person has in front of them', () {
    for (final key in <String>[
      'OFFICE_NOTE_NO_EXTRACTOR',
      'OFFICE_NOTE_POLICY_REFUSES_TEXT',
      'OFFICE_NOTE_NO_TEXT',
    ]) {
      expect(OfficeNoteText.forNote('en', key, {'ext': 'XLSX'}), contains('XLSX'),
          reason: '$key does not name the format');
    }
    // The approval refusal deliberately does not name the format: the file was not refused for its type.
    expect(OfficeNoteText.forNote('en', 'OFFICE_NOTE_TEXT_NOT_APPROVED', {'ext': 'XLSX'}),
        isNot(contains('XLSX')));
  });

  test('the route notes do not speak the extension', () {
    for (final key in <String>['OFFICE_NOTE_NATIVE', 'OFFICE_NOTE_TEXT', 'OFFICE_NOTE_TEXT_ASK']) {
      expect(OfficeNoteText.forNote('en', key, {'ext': 'DOCX'}), isNot(contains('DOCX')),
          reason: '$key is about the route, not the file type');
    }
  });

  test('an empty or unknown key answers null, never a token', () {
    expect(OfficeNoteText.forNote('en', ''), isNull);
    expect(OfficeNoteText.forNote('en', 'OFFICE_NOTE_NOT_A_KEY'), isNull);
    expect(OfficeNoteText.forNote('en', 'officeTextStatement'), isNull,
        reason: 'a key from another family must not be worded as an Office note');
  });

  test('resolve: the key wins, then the route, then the host sentence', () {
    // 1. The key the host named, even when the route says something else.
    expect(
      OfficeNoteText.resolve('en',
          key: 'OFFICE_NOTE_NO_EXTRACTOR',
          params: const {'ext': 'DOC'},
          route: 'TEXT',
          needsUserApproval: false,
          hostNote: 'host'),
      contains('DOC'),
    );
    // 2. No key: the route it named, which is what the app could word before the host sent keys.
    expect(
      OfficeNoteText.resolve('en',
          key: '', params: const {}, route: 'TEXT', needsUserApproval: false, hostNote: 'host'),
      OfficeNoteText.textEn,
    );
    // 3. Neither: the host's own sentence, verbatim. A missing key is not a licence to invent one.
    expect(
      OfficeNoteText.resolve('en',
          key: '', params: const {}, route: 'REFUSED', needsUserApproval: null, hostNote: 'host'),
      'host',
    );
    // 4. A key the table does not know falls through to the route, not to the token.
    expect(
      OfficeNoteText.resolve('en',
          key: 'OFFICE_NOTE_NOT_A_KEY',
          params: const {},
          route: 'NATIVE',
          needsUserApproval: null,
          hostNote: 'host'),
      OfficeNoteText.nativeEn,
    );
  });

  test('the English text-route note does not repeat the card body it sits above', () {
    // The card carries the loss list in officeTextBody; a note that repeated it printed the same list twice
    // on one card, which is what this guards. The Arabic entry is the host's own sentence, kept byte for
    // byte by row50_85_office_note_text_test.dart, so only the English is asserted here.
    for (final key in <String>['OFFICE_NOTE_TEXT', 'OFFICE_NOTE_TEXT_ASK']) {
      final en = OfficeNoteText.forNote('en', key)!;
      expect(en, isNot(contains('Formatting, tables, images')), reason: '$key repeats the card body');
      expect(en, isNot(contains('refused and nothing prints')), reason: '$key repeats the card body');
    }
  });
}
