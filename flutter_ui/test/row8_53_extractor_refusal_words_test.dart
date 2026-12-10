// Row 8.53, screen half: the refusal of an extractor failure is worded here, from a code.
//
// The host sends OFFICE_NOTE_NO_TEXT with the file type ("ext") and the reason as its own code ("why"),
// from ExtractFailureCodes.kt. This table is the only place those become a sentence, so the sentence is
// in the reader's language and no code reaches the screen.
//
// What must turn these red: printing the code instead of the clause (whyClause returning `code`), or
// dropping the "why" parameter, which leaves the sentence claiming a failure with no reason named.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

void main() {
  // The codes are read from the host source rather than repeated here: a code added there and not worded
  // here is exactly the failure this row is about, and it would otherwise wait for someone to notice.
  Set<String> hostCodes() {
    final source = File(
        '../app/src/main/java/com/mtolba/printerhubpro/printing/ExtractFailureCodes.kt');
    expect(source.existsSync(), isTrue, reason: 'the host codes are read from ${source.path}');
    final text = source.readAsStringSync();
    return RegExp(r'const val [A-Z_0-9]+ = "([A-Z_0-9]+)"')
        .allMatches(text)
        .map((m) => m.group(1)!)
        .toSet();
  }

  test('row8_53_the refusal names the format and the reason, and never the code', () {
    final en = OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {
      'ext': 'DOCX',
      'why': 'DOCX_NO_DOCUMENT_XML',
    })!;
    expect(
      en,
      'No text could be extracted from the DOCX file: the file holds no Word document body, so nothing will print.',
    );
    expect(en.contains('DOCX_NO_DOCUMENT_XML'), isFalse,
        reason: 'the code is an identifier, not a word a person reads');

    final ar = OfficeNoteText.forNote('ar', 'OFFICE_NOTE_NO_TEXT', const {
      'ext': 'DOCX',
      'why': 'DOCX_NO_DOCUMENT_XML',
    })!;
    expect(ar.contains('الملف لا يحتوي على متن مستند Word'), isTrue);
    expect(ar.contains('DOCX'), isTrue, reason: 'the format is named, from the ext parameter');
    expect(ar.contains('DOCX_NO_DOCUMENT_XML'), isFalse);
    expect(ar.contains('{'), isFalse, reason: 'no parameter may be left unfilled');
  });

  test('row8_53_a_pdf_and_a_picture_are_worded_as_refusals_not_as_text', () {
    // The two codes the reader gained when it stopped scraping a PDF's and a picture's own bytes. This is
    // the sentence a person sees instead of "/Type /Catalog", so it is pinned here rather than only
    // counted as present.
    expect(
      OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {
        'ext': 'PDF',
        'why': 'PDF_TEXT_UNAVAILABLE',
      }),
      'No text could be extracted from the PDF file: the app does not read text out of PDF files, so nothing will print.',
    );
    expect(
      OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {
        'ext': 'JPG',
        'why': 'IMAGE_TEXT_UNAVAILABLE',
      }),
      'No text could be extracted from the JPG file: a picture holds no text this app can read, so nothing will print.',
    );
  });

  test('row8_53_a code this table does not know says the reader did not say why', () {
    final en = OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {
      'ext': 'PDF',
      'why': 'SOMETHING_THIS_BUILD_NEVER_LEARNED',
    })!;
    expect(en.contains('the reader did not say why'), isTrue);
    expect(en.contains('SOMETHING_THIS_BUILD_NEVER_LEARNED'), isFalse,
        reason: 'an unknown code is not permission to show a token');

    // A host that sends no reason at all takes the same path: the sentence still says the failure, and
    // still does not invent a reason.
    final missing = OfficeNoteText.forNote('en', 'OFFICE_NOTE_NO_TEXT', const {'ext': 'PDF'})!;
    expect(missing.contains('the reader did not say why'), isTrue);
    expect(missing.contains('{why}'), isFalse);
  });

  test('row8_53_every code the host can send has a clause in both languages', () {
    final codes = hostCodes();
    expect(codes, isNotEmpty, reason: 'the host file holds no codes, so this test proved nothing');
    final missing = <String>[];
    for (final code in codes) {
      final clause = OfficeNoteText.whyClauses[code];
      if (clause == null) {
        missing.add(code);
        continue;
      }
      expect(clause['ar'], isNotNull, reason: 'no Arabic clause for $code');
      expect(clause['en'], isNotNull, reason: 'no English clause for $code');
      expect(clause['en']!.contains(code), isFalse, reason: '$code is printed inside its own clause');
    }
    expect(missing, isEmpty, reason: 'these codes would reach the screen with no sentence: $missing');
  });

  test('row8_53_no clause is itself a code, and the sentence reads in both languages', () {
    for (final entry in OfficeNoteText.whyClauses.entries) {
      for (final lang in const ['ar', 'en']) {
        final clause = OfficeNoteText.whyClause(lang, entry.key);
        expect(clause.trim(), isNotEmpty, reason: '${entry.key} in $lang');
        expect(RegExp(r'^[A-Z_0-9]+$').hasMatch(clause), isFalse,
            reason: '${entry.key} in $lang reads as a code, not a clause: $clause');
      }
    }
    expect(OfficeNoteText.whyClause('en', 'EMPTY_FILE'), 'the file is empty');
    expect(OfficeNoteText.whyClause('ar', 'EMPTY_FILE'), 'الملف فارغ');
  });
}
