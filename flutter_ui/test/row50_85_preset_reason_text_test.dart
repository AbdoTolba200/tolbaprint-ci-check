import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/preset_reason_text.dart';

/// Row 50.85: the host's refusal and adjustment sentences reach the screen in the language the app
/// is speaking.
///
/// One test per code, generated from the table, so a code that loses a translation, or an argument
/// that stops being substituted, fails by name. Then the two rules that keep the table honest:
/// Arabic is unchanged from what PresetValidator writes today, and every code the host can emit is
/// known here.
const Map<String, Map<String, String>> sampleArgs = {
  'preset.paperSize.unsupported': {'size': 'LETTER'},
  'job.copies.belowPrinterMin': {'min': '2'},
  'job.copies.abovePrinterMax': {'max': '99'},
  'job.pagesPerSheet.unsupported': {'n': '4'},
  'job.paperSize.notReported': {'size': 'A4'},
  'job.quality.notReported': {'quality': 'HIGH'},
  'job.mediaType.notReported': {'type': 'plain'},
};

/// The Arabic PresetValidator writes today, with its own enum labels substituted. If this changes,
/// Arabic got worse, and the row is not allowed to cost the language it already speaks.
const Map<String, String> todayArabic = {
  'preset.paperSize.unsupported':
      'حجم الورق المحفوظ غير مدعوم في هذه الطابعة؛ تم التحويل إلى ليتر بناءً على الأحجام المبلَّغة.',
  'preset.paperSource.unsupported':
      'مصدر الورق المحفوظ غير مدعوم في هذه الطابعة؛ تم التحويل إلى الوضع التلقائي.',
  'preset.colorMode.monoOnly':
      'هذه الطابعة أحادية اللون حسب قدراتها المبلَّغة؛ تم التحويل إلى أبيض وأسود.',
  'preset.duplexMode.notReported':
      'هذه الطابعة لا تُبلّغ عن دعم الطباعة على الوجهين؛ تم التحويل إلى وجه واحد.',
  'job.copies.belowOne': 'عدد النسخ يجب أن يكون 1 على الأقل.',
  'job.copies.belowPrinterMin': 'الحد الأدنى لعدد النسخ في هذه الطابعة هو 2.',
  'job.copies.abovePrinterMax': 'الحد الأقصى لعدد النسخ في هذه الطابعة هو 99.',
  'job.pagesPerSheet.unsupported': 'هذه الطابعة لا تدعم 4 صفحات في الورقة الواحدة.',
  'job.collation.notReported': 'هذه الطابعة لا تُبلّغ عن دعم ترتيب النسخ.',
  'job.borderless.unsupported': 'هذه الطابعة لا تدعم الطباعة بلا حدود.',
  'job.paperSize.notReported': 'هذه الطابعة لا تُبلّغ عن دعم حجم الورق A4.',
  'job.paperSource.notReported': 'هذه الطابعة لا تُبلّغ عن دعم هذا الدرج.',
  'job.colorMode.notReported': 'هذه الطابعة لا تُبلّغ عن دعم الطباعة الملوّنة.',
  'job.duplexMode.notReported': 'هذه الطابعة لا تُبلّغ عن دعم هذا النوع من الطباعة على الوجهين.',
  'job.quality.notReported': 'هذه الطابعة لا تُبلّغ عن دعم جودة الطباعة عالية.',
  'job.mediaType.notReported': 'هذه الطابعة لا تُبلّغ عن دعم نوع الورق plain.',
  'preset.capabilitiesChanged':
      'قدرات هذه الطابعة تغيّرت منذ حفظ هذا الإعداد؛ راجع الإعدادات قبل الطباعة.',
};

void main() {
  for (final code in PresetReasonText.codes) {
    test('$code renders in both languages and substitutes every argument', () {
      final args = sampleArgs[code] ?? const <String, String>{};
      final ar = PresetReasonText.render('ar', code, args);
      final en = PresetReasonText.render('en', code, args);
      expect(ar, isNotNull, reason: '$code has no Arabic text');
      expect(en, isNotNull, reason: '$code has no English text');
      expect(ar, isNot(contains('{')), reason: '$code left a placeholder in Arabic');
      expect(en, isNot(contains('{')), reason: '$code left a placeholder in English');
      expect(ar, isNot(equals(en)), reason: '$code renders the same in both languages');
      // The argument must actually reach the sentence.
      for (final v in args.values) {
        final shown = v == 'LETTER' ? 'ليتر' : (v == 'HIGH' ? 'عالية' : v);
        expect(ar, contains(shown), reason: '$code dropped its argument in Arabic');
      }
    });
  }

  test('Arabic is exactly what PresetValidator writes today', () {
    for (final entry in todayArabic.entries) {
      expect(
        PresetReasonText.render('ar', entry.key, sampleArgs[entry.key] ?? const {}),
        entry.value,
        reason: '${entry.key} changed the Arabic sentence',
      );
    }
  });

  test('an unknown code falls back to the host sentence, not to an invented one', () {
    const host = 'نص من المضيف لا يعرفه هذا البناء.';
    expect(
      PresetReasonText.resolve(
          locale: 'en', code: 'job.somethingNew', args: const {}, hostReason: host),
      host,
    );
    expect(PresetReasonText.render('en', 'job.somethingNew', const {}), isNull);
  });

  test('a missing or unknown argument falls back to the host sentence', () {
    const host = 'هذه الطابعة لا تُبلّغ عن دعم حجم الورق ليتر.';
    expect(
      PresetReasonText.resolve(
          locale: 'en',
          code: 'job.paperSize.notReported',
          args: const {'size': ''},
          hostReason: host),
      host,
    );
    expect(
      PresetReasonText.resolve(
          locale: 'en',
          code: 'job.paperSize.notReported',
          args: const {'size': 'FOLIO'},
          hostReason: host),
      host,
    );
    expect(
      PresetReasonText.resolve(
          locale: 'en',
          code: 'job.paperSize.notReported',
          args: const {},
          hostReason: host),
      host,
    );
  });

  test('a code with no host sentence and no translation renders as the code, not as a blank', () {
    expect(
      PresetReasonText.resolve(locale: 'en', code: 'job.unknown', args: const {}, hostReason: ''),
      'job.unknown',
    );
  });

  test('every code the host can emit is known here', () {
    // The other half of this contract lives in Kotlin. The host marks each sentence it builds with
    // `code = "..."`; anything it can emit that this table has never heard of would reach an English
    // user as Arabic, so it has to fail here first.
    final kotlin = File(
        '../app/src/main/java/com/mtolba/printerhubpro/printing/PresetValidator.kt');
    expect(kotlin.existsSync(), isTrue,
        reason: 'the host source must be readable for this contract to be checked');
    final emitted = RegExp(r'code\s*=\s*"([^"]+)"')
        .allMatches(kotlin.readAsStringSync())
        .map((m) => m.group(1)!)
        .toSet();
    final unknown = emitted.difference(PresetReasonText.codes);
    expect(unknown, isEmpty, reason: 'the host emits codes this table cannot render: $unknown');
  });
}
