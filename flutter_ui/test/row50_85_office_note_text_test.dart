import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';

/// Row 50.85, the Office text-route note: the card says it in the language the app is speaking.
///
/// One test per code, the 20 format names in both languages, the two fallbacks, and the
/// set-agreement test that reads OfficePrintPlan.kt so a code the host can emit and this table has
/// never heard of fails here before an English user reads Arabic on a confirmation card.
const Map<String, Map<String, String>> sampleArgs = {
  'office.noExtractor': {'format': 'doc'},
  'office.policyRefuses': {'format': 'xlsb'},
  'office.routeChanged': {
    'promised': 'TEXT',
    'actual': 'NATIVE',
    'firstProtocol': 'IPP',
    'lastProtocol': 'RAW',
  },
};

/// What OfficePrintPlan writes today, so the Arabic card does not change under this patch.
const Map<String, String> todayArabic = {
  'office.native':
      'أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة.',
  'office.text':
      'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.',
  'office.textAsk':
      'طباعة النص ليست طباعة الملف؛ لن أطبعها بدلًا منه قبل موافقتك: اطبع النص، أو احفظ الملف بصيغة PDF.',
  'office.textNotApproved':
      'لم يوافق المستخدم على طباعة نص الملف بدلًا من الملف نفسه، فلن يُطبع شيء. افتح شاشة التأكيد واختر طباعة النص أو احفظ الملف بصيغة PDF.',
  'office.noExtractor':
      'مستند Word قديم (DOC) غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).',
  'office.policyRefuses':
      'ملف جداول Excel الثنائي (XLSB): الطابعة لم تعلن أنها تقبل هذا النوع، وسياستك لا تسمح بطباعة النص بدلًا من الملف — أرسل الملف بصيغة PDF أو احفظه بصيغة تقبلها الطابعة.',
  'office.routeChanged':
      'تغيّر مسار الطباعة: كان المعروض TEXT عبر IPP، ونُفّذ NATIVE عبر RAW.',
};

void main() {
  for (final code in OfficeNoteText.codes) {
    test('$code renders in both languages and substitutes every argument', () {
      final args = sampleArgs[code] ?? const <String, String>{};
      final ar = OfficeNoteText.render('ar', code, args);
      final en = OfficeNoteText.render('en', code, args);
      expect(ar, isNotNull, reason: '$code has no Arabic text');
      expect(en, isNotNull, reason: '$code has no English text');
      expect(ar, isNot(contains('{')));
      expect(en, isNot(contains('{')));
      expect(ar, isNot(equals(en)));
    });
  }

  test('Arabic is exactly what OfficePrintPlan writes today', () {
    for (final entry in todayArabic.entries) {
      expect(
        OfficeNoteText.render('ar', entry.key, sampleArgs[entry.key] ?? const {}),
        entry.value,
        reason: '${entry.key} changed the Arabic sentence',
      );
    }
  });

  test('all 20 formats have a name in both languages, and Arabic is the host label', () {
    expect(OfficeNoteText.formats.length, 20);
    for (final entry in OfficeNoteText.formats.entries) {
      expect(entry.value['ar'], isNotEmpty, reason: '${entry.key} has no Arabic name');
      expect(entry.value['en'], isNotEmpty, reason: '${entry.key} has no English name');
    }
    // 20 formats, 20 distinct names in each language: two extensions that render the same name
    // would let a user read the wrong format off the card.
    expect(OfficeNoteText.formats.values.map((v) => v['ar']).toSet().length, 20);
    expect(OfficeNoteText.formats.values.map((v) => v['en']).toSet().length, 20);
  });

  test('an unknown format falls back to the host sentence instead of dropping the name', () {
    const host = 'صيغة لا يعرفها هذا البناء.';
    expect(
      OfficeNoteText.resolve(
          locale: 'en',
          code: 'office.noExtractor',
          args: const {'format': 'pages'},
          hostNote: host),
      host,
    );
  });

  test('an unknown code falls back to the host sentence', () {
    const host = 'جملة من المضيف.';
    expect(
      OfficeNoteText.resolve(locale: 'en', code: 'office.somethingNew', args: const {}, hostNote: host),
      host,
    );
  });

  test('every office code the host can emit is known here', () {
    final kotlin = File('../app/src/main/java/com/mtolba/printerhubpro/printing/OfficePrintPlan.kt');
    expect(kotlin.existsSync(), isTrue);
    final emitted = RegExp(r'code\s*=\s*"([^"]+)"')
        .allMatches(kotlin.readAsStringSync())
        .map((m) => m.group(1)!)
        .toSet();
    final unknown = emitted.difference(OfficeNoteText.codes);
    expect(unknown, isEmpty, reason: 'the host emits office codes this table cannot render: $unknown');
  });
}
