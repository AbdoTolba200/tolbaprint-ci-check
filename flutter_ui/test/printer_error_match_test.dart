import 'dart:convert';
import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_code.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_codes_data.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_error_match.dart';

void main() {
  test('generated shipped database is exactly the source JSON', () {
    expect(jsonDecode(kErrorCodeDbJson), jsonDecode(File('tool/error_code_db.json').readAsStringSync()));
    expect(kPrinterErrorCodes, hasLength(145));
    expect(kPrinterErrorCodes.where((r) => r.kind == 'light_pattern'), hasLength(20));
    for (final row in kPrinterErrorCodes) {
      expect(row.confidence, 'vendor_doc');
      expect(row.sourceUrl, startsWith('https://'));
      expect(row.explanationAr, isNotEmpty);
      expect(row.stepsAr, isNotEmpty);
      expect(row.nextStepAr.split('\n').first, '1. ${row.stepsAr.first}');
      for (final step in row.stepsAr.skip(1)) {
        if (step != row.stepsAr.first) expect(row.nextStepAr, isNot(contains(step)));
      }
      if (row.stopCondition != null) expect(row.nextStepAr, contains(row.stopCondition));
    }
  });

  test('new Canon codes return the exact vendor-backed Arabic answer', () {
    for (final code in ['E02', 'E03', 'E04', 'E05', 'E07', '#001', '#009']) {
      final found = matchPrinterErrorText(code);
      final row = kPrinterErrorCodes.singleWhere((r) => r.code == code);
      expect(found.entry, same(row), reason: code);
      expect(found.explanationAr, row.explanationAr);
      expect(found.nextStepAr, row.nextStepAr);
    }
  });

  test('every concrete printed code and vendor template resolves to its own record', () {
    for (final row in kPrinterErrorCodes.where((r) => r.kind == 'printed_error_code')) {
      for (final pattern in row.code.split(' / ').where((p) => !p.contains(' '))) {
        final sample = pattern.replaceAll(RegExp('[xyz]'), '1');
        final code = sample.startsWith('#') ? sample : sample.replaceAll('#', '1');
        expect(matchPrinterErrorText(code).entry, same(row), reason: code);
      }
    }
  });

  test('conflicting model-specific phrases are not guessed by row order', () {
    for (final phrase in ['No Toner', 'Paper jam', 'Jam Inside']) {
      final found = matchPrinterErrorText(phrase);
      expect(found.entry, isNull, reason: phrase);
      expect(found.explanationAr, isNull);
      expect(found.rawText, phrase);
    }
  });

  test('English display messages match, light patterns and Arabic meanings do not', () {
    expect(matchPrinterErrorText('No Paper').isKnown, isTrue);
    for (final row in kPrinterErrorCodes.where((r) => r.kind == 'light_pattern')) {
      expect(matchPrinterErrorText(row.code).isKnown, isFalse, reason: row.code);
    }
    for (final row in kPrinterErrorCodes) {
      expect(matchPrinterErrorText(row.explanationAr).isKnown, isFalse, reason: row.code);
    }
  });

  test('unsupported old families are removed, not merged', () {
    for (final code in ['E000-0001', 'SC541', '50.2', '13.10']) {
      final found = matchPrinterErrorText(code);
      expect(found.isKnown, isFalse, reason: code);
      expect(found.explanationAr, isNull);
      expect(found.nextStepAr, isNull);
      expect(found.rawText, code);
    }
  });

  test('only the bounded vendor code templates match', () {
    expect(matchPrinterErrorText('13.02.01').isKnown, isTrue);
    expect(matchPrinterErrorText('13.02.012').isKnown, isFalse);
    expect(matchPrinterErrorText('13.99.01').isKnown, isFalse);
    expect(matchPrinterErrorText('42.12').isKnown, isTrue);
    expect(matchPrinterErrorText('E-03').canonicalCode, 'E03');
    expect(matchPrinterErrorText('E٠٣').canonicalCode, 'E03');
    expect(matchPrinterErrorText('E03X').isKnown, isFalse);
  });

  test('unknown, model and empty input stays uninterpreted', () {
    for (final raw in ['E-77 SERVICE CALL 1234', 'HP LaserJet 4000 ready', '   ']) {
      final found = matchPrinterErrorText(raw);
      expect(found.isKnown, isFalse);
      expect(found.rawText, raw);
      expect(found.titleAr, isNull);
      expect(found.explanationAr, isNull);
      expect(found.nextStepAr, isNull);
      expect(found.vendor, isNull);
    }
  });

  const fixture = <PrinterErrorCode>[
    PrinterErrorCode(code: '50.*', vendor: 'fixture', titleAr: 'عنوان', explanationAr: 'شرح', nextStepAr: 'خطوة'),
    PrinterErrorCode(code: 'A1', aliases: ['A01'], vendor: 'fixture', titleAr: 'عنوان', explanationAr: 'شرح', nextStepAr: 'خطوة'),
  ];
  test('existing family, OCR repair, alias and multiple-hit mechanics remain', () {
    final repaired = matchPrinterErrorText('S0.2', table: fixture);
    expect(repaired.canonicalCode, '50.*');
    expect(repaired.repairedOcrDigits, isTrue);
    expect(matchPrinterErrorText('A01', table: fixture).canonicalCode, 'A1');
    final multiple = matchPrinterErrorText('A1 50.2', table: fixture);
    expect(multiple.canonicalCode, 'A1');
    expect(multiple.otherMatches.single.code, '50.*');
    expect(matchPrinterErrorText('50.12345', table: fixture).isKnown, isFalse);
  });
}
