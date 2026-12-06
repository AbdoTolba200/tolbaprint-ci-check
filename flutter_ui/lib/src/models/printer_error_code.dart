/// Vendor-backed printer faults. The generated JSON is the only shipped table.
/// Light patterns need visual input and are never matched as fault text.
/// Arabic display variants are absent in this database. Arabic meanings are
/// outputs only, never aliases for matching Arabic input.
library;

import 'dart:convert';
import 'printer_error_codes_data.dart';

class PrinterErrorCode {
  const PrinterErrorCode({
    required this.code,
    required this.vendor,
    required this.titleAr,
    required this.explanationAr,
    required this.nextStepAr,
    this.aliases = const <String>[],
    this.kind = 'printed_error_code',
    this.modelFamilies = const <String>[],
    this.displayTexts = const <String>[],
    this.stepsAr = const <String>[],
    this.stopCondition,
    this.sourceUrl = '',
    this.sourceSection = '',
    this.appAction = '',
    this.confidence = '',
  });

  final String code;
  final String vendor;
  final String titleAr;
  final String explanationAr;
  final String nextStepAr;
  final List<String> aliases;
  final String kind;
  final List<String> modelFamilies;
  final List<String> displayTexts;
  final List<String> stepsAr;
  final String? stopCondition;
  final String sourceUrl;
  final String sourceSection;
  final String appAction;
  final String confidence;

  List<String> get spellings => <String>[code, ...aliases];

  factory PrinterErrorCode.fromRecord(Map<String, dynamic> row) {
    final key = row['match_key'] as Map<String, dynamic>;
    final display = row['display_text_variants'] as Map<String, dynamic>;
    final source = row['source'] as Map<String, dynamic>;
    final steps = List<String>.from(row['steps_ar'] as List);
    final stop = row['stop_condition'] as String?;
    return PrinterErrorCode(
      code: key['value'] as String,
      kind: key['kind'] as String,
      vendor: row['vendor'] as String,
      titleAr: row['meaning_ar'] as String,
      explanationAr: row['meaning_ar'] as String,
      nextStepAr: [
        for (var i = 0; i < steps.length; i++) '${i + 1}. ${steps[i]}',
        if (stop != null && stop.trim().isNotEmpty) stop,
      ].join('\n'),
      displayTexts: <String>{
        if (display['raw'] is String) display['raw'] as String,
        if (display['en'] is String) display['en'] as String,
        if (display['ar'] is String) display['ar'] as String,
      }.toList(growable: false),
      modelFamilies: List<String>.from(row['model_families'] as List),
      stepsAr: steps,
      stopCondition: stop,
      sourceUrl: source['url'] as String,
      sourceSection: source['section'] as String,
      appAction: row['app_action'] as String,
      confidence: row['confidence'] as String,
    );
  }
}

final List<PrinterErrorCode> kPrinterErrorCodes = List<PrinterErrorCode>.unmodifiable(
  ((jsonDecode(kErrorCodeDbJson) as Map<String, dynamic>)['records'] as List)
      .map((row) => PrinterErrorCode.fromRecord(row as Map<String, dynamic>)),
);
