/// Row 50.85, second customer: the Office text-route note, in the language the app is speaking.
///
/// printing/OfficePrintPlan.noteFor builds this sentence in Arabic and the confirm screen renders it
/// verbatim, so an English card shows an English statement and answers over a paragraph of Arabic.
/// The host sends a code and its arguments next to the Arabic text; this table renders them.
///
/// Same three rules as PresetReasonText, because it is the same contract:
///  * an unknown code falls back to the host's own sentence verbatim - a code we do not know is not
///    permission to invent one;
///  * an argument this table cannot render (missing, empty, or an extension it does not know) falls
///    back the same way, because a sentence with a hole in it is worse than one in the wrong language;
///  * arguments carry the extension ("docx", "xlsb"), never the host's format label, which is an
///    Arabic name a human reads ("مستند Word قديم (DOC)"). The 20 names below are the same 20 labels
///    OfficePrintPlan.FORMATS carries, in both languages.
///
/// Known wart, kept deliberately: office.routeChanged interpolates the route names (NATIVE, TEXT,
/// REFUSED) and the protocol names (IPP, RAW, LPD, USB) exactly as the host writes them today. The
/// Arabic must not change, and giving those tokens words of their own is a wording decision, not a
/// translation one.
class OfficeNoteText {
  const OfficeNoteText._();

  static const Set<String> codes = {
    'office.native',
    'office.text',
    'office.textAsk',
    'office.textNotApproved',
    'office.noExtractor',
    'office.policyRefuses',
    'office.routeChanged',
  };

  static const Map<String, Map<String, String>> argsOf = {
    'office.noExtractor': {'format': 'format'},
    'office.policyRefuses': {'format': 'format'},
    'office.routeChanged': {
      'promised': 'raw',
      'actual': 'raw',
      'firstProtocol': 'raw',
      'lastProtocol': 'raw',
    },
  };

  static const Map<String, Map<String, String>> _text = {
    'office.native': {
      'ar': 'أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة.',
      'en': 'The original file was sent unchanged and the printer handles it. The printer said it accepts this type, but we cannot guarantee how the print will look.',
    },
    'office.text': {
      'ar': 'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.',
      'en': 'The printer did not say it accepts this type, so we extracted the text and printed that; the layout, the tables, the images and the colour are not printed.',
    },
    'office.textAsk': {
      'ar': 'طباعة النص ليست طباعة الملف؛ لن أطبعها بدلًا منه قبل موافقتك: اطبع النص، أو احفظ الملف بصيغة PDF.',
      'en': 'Printing the text is not printing the file; I will not print it in the file\'s place without your approval: print the text, or save the file as PDF.',
    },
    'office.textNotApproved': {
      'ar': 'لم يوافق المستخدم على طباعة نص الملف بدلًا من الملف نفسه، فلن يُطبع شيء. افتح شاشة التأكيد واختر طباعة النص أو احفظ الملف بصيغة PDF.',
      'en': 'The user did not approve printing the file\'s text instead of the file, so nothing will be printed. Open the confirm screen and choose to print the text, or save the file as PDF.',
    },
    'office.noExtractor': {
      'ar': '{format} غير مدعوم للطباعة داخل التطبيق، والطابعة لم تعلن أنها تقبله — أرسل الملف بصيغة PDF أو احفظه بصيغة حديثة (DOCX/XLSX/PPTX).',
      'en': '{format} cannot be printed inside the app, and the printer did not say it accepts it - send the file as PDF, or save it in a modern format (DOCX/XLSX/PPTX).',
    },
    'office.policyRefuses': {
      'ar': '{format}: الطابعة لم تعلن أنها تقبل هذا النوع، وسياستك لا تسمح بطباعة النص بدلًا من الملف — أرسل الملف بصيغة PDF أو احفظه بصيغة تقبلها الطابعة.',
      'en': '{format}: the printer did not say it accepts this type, and your policy does not allow printing the text instead of the file - send the file as PDF, or save it in a format the printer accepts.',
    },
    'office.routeChanged': {
      'ar': 'تغيّر مسار الطباعة: كان المعروض {promised} عبر {firstProtocol}، ونُفّذ {actual} عبر {lastProtocol}.',
      'en': 'The print route changed: the screen showed {promised} over {firstProtocol}, and {actual} ran over {lastProtocol}.',
    },
  };

  /// The 20 formats OfficePrintPlan.FORMATS knows, keyed by extension. Arabic is the label the host
  /// uses today, word for word, so the Arabic card does not change.
  static const Map<String, Map<String, String>> formats = {
    'docx': {'ar': 'مستند Word', 'en': 'Word document'},
    'doc': {'ar': 'مستند Word قديم (DOC)', 'en': 'old Word document (DOC)'},
    'docm': {'ar': 'مستند Word (DOCM)', 'en': 'Word document (DOCM)'},
    'dotx': {'ar': 'قالب مستند Word (DOTX)', 'en': 'Word document template (DOTX)'},
    'xlsx': {'ar': 'ملف جداول Excel (XLSX)', 'en': 'Excel workbook (XLSX)'},
    'xlsm': {'ar': 'ملف جداول Excel (XLSM)', 'en': 'Excel workbook (XLSM)'},
    'xls': {'ar': 'ملف جداول Excel القديم (XLS)', 'en': 'old Excel workbook (XLS)'},
    'xlsb': {'ar': 'ملف جداول Excel الثنائي (XLSB)', 'en': 'binary Excel workbook (XLSB)'},
    'xltx': {'ar': 'قالب جداول Excel (XLTX)', 'en': 'Excel template (XLTX)'},
    'pptx': {'ar': 'ملف عرض تقديمي (PPTX)', 'en': 'presentation (PPTX)'},
    'ppt': {'ar': 'ملف عرض تقديمي قديم (PPT)', 'en': 'old presentation (PPT)'},
    'pptm': {'ar': 'ملف عرض تقديمي (PPTM)', 'en': 'presentation (PPTM)'},
    'potx': {'ar': 'قالب عرض تقديمي (POTX)', 'en': 'presentation template (POTX)'},
    'odt': {'ar': 'مستند OpenDocument (ODT)', 'en': 'OpenDocument text (ODT)'},
    'ods': {'ar': 'جدول OpenDocument (ODS)', 'en': 'OpenDocument spreadsheet (ODS)'},
    'odp': {'ar': 'عرض OpenDocument (ODP)', 'en': 'OpenDocument presentation (ODP)'},
    'ott': {'ar': 'قالب OpenDocument (OTT)', 'en': 'OpenDocument text template (OTT)'},
    'ots': {'ar': 'قالب جدول OpenDocument (OTS)', 'en': 'OpenDocument spreadsheet template (OTS)'},
    'otp': {'ar': 'قالب عرض OpenDocument (OTP)', 'en': 'OpenDocument presentation template (OTP)'},
    'rtf': {'ar': 'مستند نصي منسق (RTF)', 'en': 'rich text document (RTF)'},
  };

  static bool _isArabic(String locale) => locale.startsWith('ar');

  /// The sentence for [code], or null when this build cannot render it honestly.
  static String? render(String locale, String? code, Map<String, String> args) {
    if (code == null || !codes.contains(code)) return null;
    final template = _text[code]![_isArabic(locale) ? 'ar' : 'en'];
    if (template == null) return null;

    final wanted = argsOf[code] ?? const <String, String>{};
    final values = <String, String>{};
    for (final entry in wanted.entries) {
      final raw = (args[entry.key] ?? '').trim();
      if (raw.isEmpty) return null;
      if (entry.value == 'format') {
        final name = formats[raw.toLowerCase()];
        if (name == null) return null;
        values[entry.key] = name[_isArabic(locale) ? 'ar' : 'en']!;
      } else {
        values[entry.key] = raw;
      }
    }

    var out = template;
    for (final entry in values.entries) {
      out = out.replaceAll('{${entry.key}}', entry.value);
    }
    if (out.contains('{') || out.contains('}')) return null;
    return out;
  }

  /// What the screen shows: the rendered sentence, or the host's own words when this build cannot
  /// render the code. Never a blank line when the host sent something.
  static String resolve({
    required String locale,
    required String? code,
    required Map<String, String> args,
    required String hostNote,
  }) {
    final rendered = render(locale, code, args);
    if (rendered != null) return rendered;
    if (hostNote.trim().isNotEmpty) return hostNote;
    return code ?? '';
  }
}
