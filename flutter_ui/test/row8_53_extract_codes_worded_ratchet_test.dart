// Row 8.53 ratchet: every code the extractors can raise has a sentence, and the code itself is
// never printed to a person.
//
// The list of codes is read out of ExtractFailureCodes.kt, not written here. A hand-written list is
// how a seventh code ships silently: this test failed to notice twice already, once for the two
// source codes the adapter raises before any format reader sees the file. Reading the object means
// a new code fails this test the day it is added, whether or not anyone remembers this file.
//
// Two properties, both of them things a person would notice if they broke:
//  * every code has a clause in both languages, so a refusal is never worded with the "the reader
//    did not say why" fallback when the reader did say why;
//  * the code token itself never reaches the sentence. A token is not a reason, and a person cannot
//    act on one.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

/// The failure codes, as the Kotlin object declares them.
Set<String> readCodes() {
  File? source;
  for (final path in const [
    '../app/src/main/java/com/mtolba/printerhubpro/printing/ExtractFailureCodes.kt',
    'app/src/main/java/com/mtolba/printerhubpro/printing/ExtractFailureCodes.kt',
  ]) {
    final candidate = File(path);
    if (candidate.existsSync()) {
      source = candidate;
      break;
    }
  }
  expect(source, isNotNull,
      reason: 'ExtractFailureCodes.kt was not found from ${Directory.current.path}; '
          'this ratchet cannot read the code list, so it cannot guard anything');
  final text = source!.readAsStringSync();
  final codes = <String>{};
  for (final match in RegExp(r'const\s+val\s+[A-Z0-9_]+\s*=\s*"([A-Z0-9_]+)"').allMatches(text)) {
    codes.add(match.group(1)!);
  }
  // The object also lists them in `all`; if the two ever disagree, one of them is wrong and the
  // ratchet should say so rather than silently guarding the shorter list.
  final listed = RegExp(r'val\s+all:\s*Set<String>\s*=\s*setOf\(([^)]*)\)', dotAll: true)
      .firstMatch(text);
  expect(listed, isNotNull, reason: 'ExtractFailureCodes.all was not found in the Kotlin source');
  final inAll = RegExp(r'[A-Z][A-Z0-9_]+')
      .allMatches(listed!.group(1)!)
      .map((m) => m.group(0)!)
      .toSet();
  expect(inAll, codes,
      reason: 'ExtractFailureCodes.all and the declared constants disagree: '
          'only in all: ${inAll.difference(codes)}, only declared: ${codes.difference(inAll)}');
  return codes;
}

void main() {
  // Read inside setUpAll: expect() is not allowed outside a test body.
  late Set<String> codes;
  setUpAll(() {
    codes = readCodes();
  });

  test('the code list was actually read', () {
    expect(codes.length, greaterThan(10),
        reason: 'only ${codes.length} codes were read, which means the parse is wrong');
  });

  test('every extract failure code has a sentence in both languages', () {
    final missing = <String>[];
    final empty = <String>[];
    for (final code in codes) {
      if (!OfficeNoteText.whyCodes.contains(code)) {
        missing.add(code);
        continue;
      }
      final clause = OfficeNoteText.whyClauses[code]!;
      final ar = clause['ar']!;
      final en = clause['en']!;
      if (ar.trim().isEmpty || en.trim().isEmpty) empty.add(code);
    }
    expect(missing, isEmpty,
        reason: 'these codes fall through to "the reader did not say why": $missing');
    expect(empty, isEmpty, reason: 'these codes have an empty clause: $empty');
  });

  test('a code never appears in the sentence a person reads', () {
    final leaked = <String>[];
    for (final code in codes) {
      for (final locale in const ['ar', 'en']) {
        final sentence = OfficeNoteText.forNote(
          locale,
          'OFFICE_NOTE_NO_TEXT',
          {'ext': 'DOCX', 'why': code},
        )!;
        if (sentence.contains(code)) leaked.add('$code ($locale)');
        // The refusal itself must not read as though the job went out.
        expect(sentence.contains('nothing will print') || sentence.contains('فلن يُطبع شيء'), isTrue,
            reason: 'the $code refusal does not say that nothing prints: $sentence');
      }
    }
    expect(leaked, isEmpty, reason: 'the code token reached the sentence: $leaked');
  });

  test('the four refusals that carry no reason are worded too', () {
    for (final key in const [
      'OFFICE_NOTE_NO_EXTRACTOR',
      'OFFICE_NOTE_POLICY_REFUSES_TEXT',
      'OFFICE_NOTE_TEXT_NOT_APPROVED',
      'OFFICE_NOTE_NO_TEXT',
    ]) {
      for (final locale in const ['ar', 'en']) {
        final sentence = OfficeNoteText.forNote(locale, key, {'ext': 'DOCX', 'why': 'EMPTY_FILE'});
        expect(sentence, isNotNull, reason: '$key has no sentence in $locale');
        expect(sentence!.contains('{'), isFalse,
            reason: '$key left a placeholder unfilled in $locale: $sentence');
      }
    }
  });
}
