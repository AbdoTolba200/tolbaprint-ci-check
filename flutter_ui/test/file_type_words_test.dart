import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/file_type_words.dart';

/// The file-type label: the host's stored value stays the key, and the screen shows the word for it.
///
/// What must turn these red: a word that only exists in one language; a key that stops matching the value the
/// host writes; a label that replaces the raw value instead of sitting beside it; and a search that stops
/// finding a job by the word the chip now shows.
void main() {
  test('every word exists in both languages', () {
    expect(fileTypeWords, isNotEmpty);
    for (final entry in fileTypeWords.entries) {
      expect(entry.value['ar'], isNotEmpty, reason: '${entry.key} has no Arabic');
      expect(entry.value['en'], isNotEmpty, reason: '${entry.key} has no English');
    }
  });

  test('the host still writes the types this table words', () {
    final src = File(
            '../app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt')
        .readAsStringSync();
    for (final raw in const ['Text', 'Prepared files', 'Files']) {
      expect(src.contains('"$raw"'), isTrue,
          reason: 'the host no longer writes "$raw", so this table is naming something that is not there');
      expect(fileTypeWords.containsKey(raw.toLowerCase()), isTrue,
          reason: '"$raw" is written by the host and has no word here');
    }
  });

  test('the word is in the language on screen, and the key is matched loosely', () {
    expect(fileTypeWord('ar', 'Text'), 'نص');
    expect(fileTypeWord('en', 'Text'), 'Text');
    expect(fileTypeWord('ar', '  TEXT '), 'نص');
    expect(fileTypeWord('ar', 'Prepared files'), 'ملفات مجهّزة');
    expect(fileTypeWord('en', 'Files'), 'Files');
    // An unknown type is shown as the host sent it, never guessed at.
    expect(fileTypeWord('ar', 'Spreadsheet'), 'Spreadsheet');
    expect(fileTypeWord('ar', ''), '');
  });

  test('a person searching the word on screen finds the job', () {
    // The chip says "نص" now, so typing that has to find a Text job.
    expect(fileTypeMatchesQuery('ar', 'Text', 'نص'), isTrue);
    // And the stored value still matches, so the search does not narrow for anyone who knows it.
    expect(fileTypeMatchesQuery('en', 'Text', 'text'), isTrue);
    expect(fileTypeMatchesQuery('en', 'Prepared files', 'prepared'), isTrue);
    expect(fileTypeMatchesQuery('ar', 'Files', 'ملف'), isTrue);
    expect(fileTypeMatchesQuery('ar', 'Text', 'printer'), isFalse);
    expect(fileTypeMatchesQuery('ar', 'Text', ''), isTrue);
  });

  sourceGuardTests();
}

/// Where the label has to be used, read from the source rather than driven through a widget.
///
/// The same shape the refusal and reach tests use: this is not a behaviour witness, it is a guard against the
/// change being reverted, and it says so. A widget test of the tile would be better and there is not one to
/// extend here; if one is added, this block can go.
void sourceGuardTests() {
  test('the tile shows the word, and the raw value is not upper-cased at it', () {
    final src = File('lib/src/screens/live_job_screen.dart').readAsStringSync();
    expect(src.contains('fileTypeWord('), isTrue,
        reason: 'the live job tile stopped wording the type');
    expect(src.contains('fileType.toUpperCase()'), isFalse,
        reason: 'the tile is showing the host\'s English value again');
  });

  test('the chips word the label and the search tries it', () {
    final src = File('lib/src/screens/job_history_screen.dart').readAsStringSync();
    expect(src.contains('label: fileTypeWord('), isTrue,
        reason: 'the type chips stopped wording the label');
    expect(src.contains('fileTypeMatchesQuery('), isTrue,
        reason: 'the search stopped trying the word on screen');
  });
}
