/// Row 50.85: the refusal and adjustment sentences, in the language the app is speaking.
///
/// The host builds these sentences in Arabic (printing/PresetValidator.kt) and the setup screen
/// shows the host's own words verbatim (print_setup_screen.dart:240-253), so an English user reads
/// an English label above an Arabic reason. The host sends a `code` and its `args` next to the
/// Arabic `reason`; this table turns the code into text in the current language.
///
/// Three rules, all of them about not inventing:
///  * An UNKNOWN code falls back to the host's `reason` verbatim. A code this build has never heard
///    of is not permission to invent a sentence.
///  * An argument this table cannot render - missing, empty, or an enum name it does not know -
///    falls back the same way. A sentence with a hole in it is worse than one in the wrong
///    language, and the fallback is the path that can be proved in one test.
///  * Arguments carry enum NAMES (LETTER, TRAY1, HIGH), never labels. The Kotlin labels are Arabic
///    words ("ليتر", "الدرج 1", "عالية"), and letting them travel into an English sentence is the
///    same defect as the capability payload's key/id mismatch, one layer down.
///
/// The Arabic renderings below are the sentences PresetValidator writes today, word for word, with
/// the same enum labels substituted. Arabic must not get worse for this change to be worth making,
/// and a test asserts exactly that.
class PresetReasonText {
  const PresetReasonText._();

  /// Every code this build can render. The host may emit only these; a code outside this set
  /// reaches the user as the host's Arabic, which is the fallback, not a crash.
  static const Set<String> codes = {
    'preset.paperSize.unsupported',
    'preset.paperSource.unsupported',
    'preset.colorMode.monoOnly',
    'preset.duplexMode.notReported',
    'preset.invalid.paperSource',
    'preset.invalid.paperSize',
    'preset.invalid.colorMode',
    'preset.invalid.duplexMode',
    'job.copies.belowOne',
    'job.copies.belowPrinterMin',
    'job.copies.abovePrinterMax',
    'job.pagesPerSheet.unsupported',
    'job.collation.notReported',
    'job.borderless.unsupported',
    'job.paperSize.notReported',
    'job.paperSource.notReported',
    'job.colorMode.notReported',
    'job.duplexMode.notReported',
    'job.quality.notReported',
    'job.mediaType.notReported',
    'preset.capabilitiesChanged',
  };

  /// Argument kinds per code. `paperSize` and `quality` are enum names the tables below localize;
  /// `raw` is passed through (a number, or a token the printer itself reported).
  static const Map<String, Map<String, String>> argsOf = {
    'preset.paperSize.unsupported': {'size': 'paperSize'},
    'job.copies.belowPrinterMin': {'min': 'raw'},
    'job.copies.abovePrinterMax': {'max': 'raw'},
    'job.pagesPerSheet.unsupported': {'n': 'raw'},
    'job.paperSize.notReported': {'size': 'paperSize'},
    'job.quality.notReported': {'quality': 'quality'},
    'job.mediaType.notReported': {'type': 'raw'},
  };

  static const Map<String, Map<String, String>> _text = {
    'preset.paperSize.unsupported': {
      'ar': 'حجم الورق المحفوظ غير مدعوم في هذه الطابعة؛ تم التحويل إلى {size} بناءً على الأحجام المبلَّغة.',
      'en': 'The saved paper size is not supported by this printer; switched to {size} based on the sizes it reported.',
    },
    'preset.paperSource.unsupported': {
      'ar': 'مصدر الورق المحفوظ غير مدعوم في هذه الطابعة؛ تم التحويل إلى الوضع التلقائي.',
      'en': 'The saved paper source is not supported by this printer; switched to automatic.',
    },
    'preset.colorMode.monoOnly': {
      'ar': 'هذه الطابعة أحادية اللون حسب قدراتها المبلَّغة؛ تم التحويل إلى أبيض وأسود.',
      'en': 'This printer is monochrome according to the capabilities it reported; switched to black and white.',
    },
    'preset.duplexMode.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم الطباعة على الوجهين؛ تم التحويل إلى وجه واحد.',
      'en': 'This printer does not report support for two-sided printing; switched to one side.',
    },
    'preset.invalid.paperSource': {
      'ar': 'الإعداد المحفوظ لمصدر الورق مفقود؛ يرجى إعادة ضبط الإعداد الافتراضي للطابعة.',
      'en': "The saved setting for paper source is missing; reset the printer's default setting.",
    },
    'preset.invalid.paperSize': {
      'ar': 'الإعداد المحفوظ لحجم الورق مفقود؛ يرجى إعادة ضبط الإعداد الافتراضي للطابعة.',
      'en': "The saved setting for paper size is missing; reset the printer's default setting.",
    },
    'preset.invalid.colorMode': {
      'ar': 'الإعداد المحفوظ لوضع الألوان مفقود؛ يرجى إعادة ضبط الإعداد الافتراضي للطابعة.',
      'en': "The saved setting for colour mode is missing; reset the printer's default setting.",
    },
    'preset.invalid.duplexMode': {
      'ar': 'الإعداد المحفوظ لوضع الوجهين مفقود؛ يرجى إعادة ضبط الإعداد الافتراضي للطابعة.',
      'en': "The saved setting for two-sided printing is missing; reset the printer's default setting.",
    },
    'job.copies.belowOne': {
      'ar': 'عدد النسخ يجب أن يكون 1 على الأقل.',
      'en': 'Copies must be at least 1.',
    },
    'job.copies.belowPrinterMin': {
      'ar': 'الحد الأدنى لعدد النسخ في هذه الطابعة هو {min}.',
      'en': "This printer's minimum is {min} copies.",
    },
    'job.copies.abovePrinterMax': {
      'ar': 'الحد الأقصى لعدد النسخ في هذه الطابعة هو {max}.',
      'en': "This printer's maximum is {max} copies.",
    },
    'job.pagesPerSheet.unsupported': {
      'ar': 'هذه الطابعة لا تدعم {n} صفحات في الورقة الواحدة.',
      'en': 'This printer does not support {n} pages per sheet.',
    },
    'job.collation.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم ترتيب النسخ.',
      'en': 'This printer does not report support for collating copies.',
    },
    'job.borderless.unsupported': {
      'ar': 'هذه الطابعة لا تدعم الطباعة بلا حدود.',
      'en': 'This printer does not support borderless printing.',
    },
    'job.paperSize.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم حجم الورق {size}.',
      'en': 'This printer does not report support for paper size {size}.',
    },
    'job.paperSource.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم هذا الدرج.',
      'en': 'This printer does not report support for this tray.',
    },
    'job.colorMode.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم الطباعة الملوّنة.',
      'en': 'This printer does not report support for colour printing.',
    },
    'job.duplexMode.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم هذا النوع من الطباعة على الوجهين.',
      'en': 'This printer does not report support for this kind of two-sided printing.',
    },
    'job.quality.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم جودة الطباعة {quality}.',
      'en': 'This printer does not report support for {quality} print quality.',
    },
    'job.mediaType.notReported': {
      'ar': 'هذه الطابعة لا تُبلّغ عن دعم نوع الورق {type}.',
      'en': 'This printer does not report support for paper type {type}.',
    },
    'preset.capabilitiesChanged': {
      'ar': 'قدرات هذه الطابعة تغيّرت منذ حفظ هذا الإعداد؛ راجع الإعدادات قبل الطباعة.',
      'en': "This printer's capabilities changed since this preset was saved; review the settings before printing.",
    },
  };

  /// PaperSize enum names to words. The Arabic column is the label PresetValidator uses today.
  static const Map<String, Map<String, String>> _paperSize = {
    'A4': {'ar': 'A4', 'en': 'A4'},
    'A5': {'ar': 'A5', 'en': 'A5'},
    'LETTER': {'ar': 'ليتر', 'en': 'Letter'},
    'LEGAL': {'ar': 'ليجال', 'en': 'Legal'},
    'UNKNOWN': {'ar': 'حسب الطابعة', 'en': "the printer's default"},
  };

  /// PrintQuality enum names to words, same rule.
  static const Map<String, Map<String, String>> _quality = {
    'DRAFT': {'ar': 'مسودة', 'en': 'draft'},
    'NORMAL': {'ar': 'عادي', 'en': 'normal'},
    'HIGH': {'ar': 'عالية', 'en': 'high'},
    'UNKNOWN': {'ar': 'حسب الطابعة', 'en': "the printer's default"},
  };

  static bool _isArabic(String locale) => locale.startsWith('ar');

  /// The sentence for [code], or null when this build cannot render it honestly.
  static String? render(String locale, String? code, Map<String, String> args) {
    if (code == null || !codes.contains(code)) return null;
    final row = _text[code]!;
    final template = row[_isArabic(locale) ? 'ar' : 'en'];
    if (template == null) return null;

    final wanted = argsOf[code] ?? const <String, String>{};
    final values = <String, String>{};
    for (final entry in wanted.entries) {
      final raw = (args[entry.key] ?? '').trim();
      if (raw.isEmpty) return null;
      switch (entry.value) {
        case 'paperSize':
          final word = _paperSize[raw.toUpperCase()];
          if (word == null) return null;
          values[entry.key] = word[_isArabic(locale) ? 'ar' : 'en']!;
          break;
        case 'quality':
          final word = _quality[raw.toUpperCase()];
          if (word == null) return null;
          values[entry.key] = word[_isArabic(locale) ? 'ar' : 'en']!;
          break;
        default:
          values[entry.key] = raw;
      }
    }

    var out = template;
    for (final entry in values.entries) {
      out = out.replaceAll('{${entry.key}}', entry.value);
    }
    // A placeholder left behind means this build does not know the whole code: fall back.
    if (out.contains('{') || out.contains('}')) return null;
    return out;
  }

  /// What the screen shows: the translated sentence when it can be built, the host's own words
  /// otherwise. [hostReason] is never empty when the host sent one; when it is empty the code is
  /// shown, which at least names the defect instead of printing a blank line.
  static String resolve({
    required String locale,
    required String? code,
    required Map<String, String> args,
    required String hostReason,
  }) {
    final rendered = render(locale, code, args);
    if (rendered != null) return rendered;
    if (hostReason.trim().isNotEmpty) return hostReason;
    return code ?? '';
  }
}
