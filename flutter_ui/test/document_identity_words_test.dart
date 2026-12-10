// The document-identity warning line: four codes, worded here, in the language on screen.
//
// The host sends a code (DocumentSendPolicy.kt) and this table is the only place it becomes a sentence. The
// codes are read from the host source rather than repeated here, so a fifth outcome added there and not
// worded here fails this test instead of reaching a row as a token.
//
// What must turn these red: printing the code instead of a sentence; dropping the "printed anyway" from the
// unreadable sentence, which would let it read as an all-clear; and filling a number without isolating it,
// which paints it on the wrong side of an Arabic line.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/document_identity_words.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

void main() {
  Set<String> hostCodes() {
    final source = File(
        '../app/src/main/java/com/mtolba/printerhubpro/printing/DocumentSendPolicy.kt');
    expect(source.existsSync(), isTrue, reason: 'the host codes are read from ${source.path}');
    final text = source.readAsStringSync();
    return RegExp(r'const val CODE_[A-Z_0-9]+ = "([A-Z_0-9]+)"')
        .allMatches(text)
        .map((m) => m.group(1)!)
        .toSet();
  }

  test('every code the host can send is worded in both languages', () {
    final codes = hostCodes();
    expect(codes, isNotEmpty, reason: 'the host file holds no codes, so this test proved nothing');
    final missing = <String>[];
    for (final code in codes) {
      final words = kDocumentIdentityWording[code];
      if (words == null) {
        missing.add(code);
        continue;
      }
      expect(words['ar'], isNotNull, reason: 'no Arabic wording for $code');
      expect(words['en'], isNotNull, reason: 'no English wording for $code');
      expect(words['en']!.contains(code), isFalse, reason: '$code is printed inside its own sentence');
      expect(words['ar']!.contains(code), isFalse, reason: '$code is printed inside its own sentence');
    }
    expect(missing, isEmpty,
        reason: 'these codes would reach the row with no sentence: $missing');
    expect(codes, hasLength(kDocumentIdentityWording.length),
        reason: 'the table words a code the host cannot send, or misses one');
  });

  test('the unreadable sentence says it printed anyway, and never reads as an all-clear', () {
    expect(
      documentIdentityWarning('en', 'DOCUMENT_UNREADABLE'),
      'This PDF could not be read well enough to count its pages, and it printed anyway.',
    );
    final en = documentIdentityWarning('en', 'DOCUMENT_UNREADABLE')!;
    expect(en.toLowerCase().contains('no problems'), isFalse);
    expect(en.toLowerCase().contains('printed anyway'), isTrue,
        reason: 'without it, a person reads an unchecked document as a checked one');
    expect(documentIdentityWarning('ar', 'DOCUMENT_UNREADABLE')!.contains('طُبعت المهمة على أي حال'), isTrue);
  });

  test('the refusal says nothing printed, and keeps the counts apart', () {
    final en = documentIdentityWarning('en', 'DOCUMENT_PAGES_MISSING',
        params: const {'found': '2', 'expected': '4'})!;
    expect(en, '${isolateValue('2')} of ${isolateValue('4')} pages were rendered. This job did not print.');
    expect(en.contains('{'), isFalse);

    final ar = documentIdentityWarning('ar', 'DOCUMENT_PAGES_MISSING',
        params: const {'found': '2', 'expected': '4'})!;
    expect(ar.contains(isolateValue('2')), isTrue, reason: 'a number in an Arabic line carries its direction');
    expect(ar.contains('لم تُطبع هذه المهمة'), isTrue);
  });

  test('a code that arrives without its numbers still reads', () {
    final en = documentIdentityWarning('en', 'DOCUMENT_PAGES_MISSING')!;
    expect(en, 'This job did not print.');
    final size = documentIdentityWarning('en', 'DOCUMENT_PAGE_SIZE_CHANGED')!;
    expect(size.startsWith('was rendered'), isTrue, reason: 'the optional clause is dropped, not left as a hole');
    expect(size.contains('{'), isFalse);
  });

  test('a code this build does not know says the app could not check, never the token', () {
    final en = documentIdentityWarning('en', 'DOCUMENT_SOMETHING_NEW')!;
    expect(en, 'The app could not check the document this job printed.');
    expect(en.contains('DOCUMENT_SOMETHING_NEW'), isFalse);
    expect(documentIdentityWarning('ar', 'DOCUMENT_SOMETHING_NEW')!.contains('DOCUMENT_'), isFalse);
  });

  test('text that is not a code is not reworded', () {
    expect(documentIdentityWarning('en', ''), isNull);
    expect(documentIdentityWarning('en', 'the printer ran out of paper'), isNull);
  });

  test('no sentence is empty in either language, and none shows a placeholder', () {
    for (final code in kDocumentIdentityWording.keys) {
      for (final lang in const ['ar', 'en']) {
        final line = documentIdentityWarning(lang, code,
            params: const {'found': '1', 'expected': '3', 'page': '2'})!;
        expect(line.trim(), isNotEmpty, reason: '$code in $lang');
        expect(line.contains('{'), isFalse, reason: '$code in $lang leaves a placeholder: $line');
        expect(line.contains('[['), isFalse, reason: '$code in $lang leaves an optional marker: $line');
        expect(line.contains(code), isFalse, reason: '$code in $lang prints the code');
      }
    }
  });
}
