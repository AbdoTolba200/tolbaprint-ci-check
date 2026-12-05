/// Tests for the printer error-code table and the matcher that reads it
/// (spec 52.4). Plain unit tests over fixture text: no widget, no bridge, no
/// network, because the matcher is pure Dart.
///
/// The load-bearing case is the unknown one. If these tests pass while an
/// unknown code comes back with an explanation, the row is worse than not
/// built, so the unknown tests assert the absence of every explanation field,
/// not just that no exception was thrown.
library;

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_code.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_match.dart';

final RegExp _arabic = RegExp(r'[\u0600-\u06FF]');

bool _isArabic(String text) => _arabic.hasMatch(text);

/// Comparison form used by the table-integrity tests. Kept here rather than
/// exported from the matcher so the tests state the invariant themselves.
String _key(String spelling) {
  final bare = spelling.endsWith('*')
      ? spelling.substring(0, spelling.length - 1)
      : spelling;
  return bare.replaceAll(RegExp(r'[.\-]'), '').toUpperCase();
}

void main() {
  group('a code the table knows', () {
    test('a jam code read off the screen gets its Arabic explanation and one '
        'next step', () {
      const screen = 'HP LaserJet M404dn\n13.10 PAPER JAM OPEN INPUT TRAYS';
      final match = matchPrinterErrorText(screen);

      expect(match.isKnown, isTrue);
      expect(match.canonicalCode, '13.*');
      expect(match.seenCode, '13.10');
      expect(match.vendor, 'HP LaserJet');
      expect(match.titleAr, isNotEmpty);
      expect(match.explanationAr, isNotEmpty);
      expect(match.nextStepAr, isNotEmpty);
      expect(_isArabic(match.explanationAr!), isTrue);
      expect(_isArabic(match.nextStepAr!), isTrue);
      expect(match.rawText, screen, reason: 'the text as read is kept');
      expect(match.unrecognizedCodes, isEmpty,
          reason: 'M404DN is a model name, not an error code to report');
    });

    test('a Canon fixing code with its four-digit suffix matches the family '
        'row', () {
      final match = matchPrinterErrorText('E000-0001  CALL FOR SERVICE');
      expect(match.canonicalCode, 'E000*');
      expect(match.seenCode, 'E000-0001');
      expect(match.repairedOcrDigits, isFalse);
      expect(match.explanationAr, isNotNull);
    });

    test('a Ricoh service code matches', () {
      final match = matchPrinterErrorText('SC541');
      expect(match.canonicalCode, 'SC541*');
      expect(match.nextStepAr, isNotNull);
    });

    test('a code printed with Arabic-Indic digits still matches', () {
      final match = matchPrinterErrorText('E\u0660\u0660\u0660');
      expect(match.canonicalCode, 'E000*');
    });
  });

  group('a code the table does not know', () {
    test('comes back as raw text with no explanation at all', () {
      const screen = 'E-77 SERVICE CALL 1234';
      final match = matchPrinterErrorText(screen);

      expect(match.isKnown, isFalse);
      expect(match.entry, isNull);
      expect(match.titleAr, isNull);
      expect(match.explanationAr, isNull);
      expect(match.nextStepAr, isNull);
      expect(match.vendor, isNull);
      expect(match.canonicalCode, isNull);
      expect(match.seenCode, isNull);
      expect(match.rawText, screen);
      expect(match.unrecognizedCodes, contains('E-77'));
    });

    test('one character away from a known code is not explained', () {
      final match = matchPrinterErrorText('SC549');
      expect(match.isKnown, isFalse);
      expect(match.explanationAr, isNull);
    });

    test('a model number is not treated as an error code', () {
      final match = matchPrinterErrorText('HP LaserJet 4000 ready');
      expect(match.isKnown, isFalse);
      expect(match.unrecognizedCodes, isEmpty,
          reason: 'a bare number is not code-shaped, so it is not reported');
    });

    test('blank text is unknown, not an empty success', () {
      final match = matchPrinterErrorText('   ');
      expect(match.isKnown, isFalse);
      expect(match.rawText, '   ');
      expect(match.unrecognizedCodes, isEmpty);
      expect(match.explanationAr, isNull);
    });
  });

  group('reading a whole screen', () {
    test('two different known codes: the first is explained and the second is '
        'named, never merged', () {
      final match = matchPrinterErrorText('E000-0001\n50.2 FUSER ERROR');
      expect(match.canonicalCode, 'E000*');
      expect(match.hasOtherMatches, isTrue);
      expect(match.otherMatches.map((row) => row.code), contains('50.*'));
      expect(match.explanationAr, match.entry!.explanationAr,
          reason: 'the explanation is the first code only');
    });

    test('a letter OCR read for a digit is repaired and the repair is '
        'reported', () {
      final match = matchPrinterErrorText('S0.2 FUSER ERROR');
      expect(match.canonicalCode, '50.*');
      expect(match.seenCode, 'S0.2');
      expect(match.repairedOcrDigits, isTrue);
      expect(match.explanationAr, isNotNull);
    });

    test('an alias in the table matches its code', () {
      const table = <PrinterErrorCode>[
        PrinterErrorCode(
          code: 'A1',
          aliases: <String>['A01'],
          vendor: 'test maker',
          titleAr: 'عنوان',
          explanationAr: 'شرح',
          nextStepAr: 'خطوة',
        ),
      ];
      expect(
        matchPrinterErrorText('A1', table: table).canonicalCode,
        'A1',
      );
      expect(
        matchPrinterErrorText('A01', table: table).canonicalCode,
        'A1',
        reason: 'the alias resolves to the same row',
      );
    });
  });

  group('the table itself', () {
    test('every row has a code, a vendor and three Arabic strings', () {
      expect(kPrinterErrorCodes, isNotEmpty);
      for (final row in kPrinterErrorCodes) {
        expect(row.code.trim(), isNotEmpty);
        expect(row.vendor.trim(), isNotEmpty);
        expect(row.titleAr.trim(), isNotEmpty, reason: row.code);
        expect(row.explanationAr.trim(), isNotEmpty, reason: row.code);
        expect(row.nextStepAr.trim(), isNotEmpty, reason: row.code);
        expect(_isArabic(row.titleAr), isTrue, reason: row.code);
        expect(_isArabic(row.explanationAr), isTrue, reason: row.code);
        expect(_isArabic(row.nextStepAr), isTrue, reason: row.code);
        for (final alias in row.aliases) {
          expect(alias.trim(), isNotEmpty, reason: row.code);
        }
      }
    });

    test('no two rows claim the same code or the same family', () {
      final exact = <String, String>{};
      final families = <String, String>{};
      for (final row in kPrinterErrorCodes) {
        for (final spelling in row.spellings) {
          final key = _key(spelling);
          expect(key, isNotEmpty, reason: '${row.code} has an empty spelling');
          final bucket = spelling.endsWith('*') ? families : exact;
          expect(bucket.containsKey(key), isFalse,
              reason: '${row.code} and ${bucket[key]} both claim $spelling');
          bucket[key] = row.code;
        }
      }
    });
  });
}
