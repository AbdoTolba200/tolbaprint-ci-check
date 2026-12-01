import '../models/app_models.dart';

/// Phase 2 (part 2): plain-Dart helpers for the confirm step.
///
/// 1. [PrintReadiness.blockers] answers "why is Print disabled?" so the user
///    never faces a grey button with no explanation.
/// 2. [PrintReadiness.optionLabel] turns raw ids (MONO, DUPLEX_LONG) into the
///    printer's own option labels for the summary.
/// 3. [PrintReadiness.looksLikeAuthFailure] spots "printer wants a password"
///    errors (Phase 1 reasons) so the UI can offer a direct fix.
enum JobFailureKind { auth, uncertain, documentFormat, other }

enum ReadinessBlocker { noPrinter, capabilityNotReady, pageCountUnknown }

class PrintReadiness {
  const PrintReadiness._();

  static List<ReadinessBlocker> blockers({
    required bool hasPrinter,
    required PrintSetupVm setup,
  }) {
    final out = <ReadinessBlocker>[];
    if (!hasPrinter) out.add(ReadinessBlocker.noPrinter);
    if (!setup.canSubmit) out.add(ReadinessBlocker.capabilityNotReady);
    return out;
  }

  static String blockerText(ReadinessBlocker blocker, String locale) {
    final ar = locale == 'ar';
    switch (blocker) {
      case ReadinessBlocker.noPrinter:
        return ar ? 'اختر طابعة أولًا.' : 'Pick a printer first.';
      case ReadinessBlocker.capabilityNotReady:
        return ar
            ? 'التطبيق لم يتأكد بعد أن الطابعة جاهزة لهذا المستند. جرّب تحديث الإعدادات أو افحص الطابعة.'
            : 'The app has not confirmed this printer can take this document yet. Refresh the settings or check the printer.';
      case ReadinessBlocker.pageCountUnknown:
        return ar ? 'عدد الصفحات غير معروف.' : 'Page count is unknown.';
    }
  }

  /// Label of [id] inside [options], or [id] itself when not listed.
  static String optionLabel(List<OptionItemVm> options, String id) {
    for (final option in options) {
      if (option.id == id && option.label.isNotEmpty) return option.label;
    }
    return id;
  }

  static bool looksLikeAuthFailure(String message) {
    final m = message.toLowerCase();
    return m.contains('http 401') ||
        m.contains('http 403') ||
        m.contains('status 401') ||
        m.contains('status 403') ||
        m.contains('requires a username') ||
        m.contains('rejected the saved credentials') ||
        m.contains('not-authenticated') ||
        m.contains('not-authorized') ||
        m.contains('كلمة المرور') ||
        m.contains('اسم مستخدم');
  }

  /// Phase 2d: classifies a failed job's reason so the UI can offer the right next step.
  static JobFailureKind failureKind(String reason) {
    if (looksLikeAuthFailure(reason)) return JobFailureKind.auth;
    final m = reason.toLowerCase();
    if (m.contains('uncertain') || m.contains('غير مؤكد')) return JobFailureKind.uncertain;
    // IPP client-error-document-format-not-supported / -error (0x040A/0x0411):
    // the printer rejected the file format itself (e.g. a raw image it cannot
    // take). Only IPP reports this; RAW/LPD have no format negotiation.
    if (m.contains('document-format')) return JobFailureKind.documentFormat;
    return JobFailureKind.other;
  }

  static String failureHint(JobFailureKind kind, String locale) {
    final ar = locale == 'ar';
    switch (kind) {
      case JobFailureKind.auth:
        return ar
            ? 'الطابعة طلبت اسم مستخدم وكلمة مرور. احفظهم في صفحة الطابعة وأعد المحاولة.'
            : 'The printer wants a username and password. Save them on the printer page, then retry.';
      case JobFailureKind.uncertain:
        return ar
            ? 'النتيجة غير مؤكدة: ممكن الطابعة طبعت. شوف الطابعة قبل إعادة المحاولة علشان ما تتكررش الطباعة.'
            : 'The result is uncertain: the printer may have printed. Check the printer before retrying to avoid a duplicate.';
      case JobFailureKind.documentFormat:
        return ar
            ? 'الطابعة رفضت صيغة الملف نفسها (مش مشكلة اتصال). حوّل الملف إلى PDF وأعد المحاولة.'
            : 'The printer rejected the file format itself (not a connection problem). Convert the file to PDF and retry.';
      case JobFailureKind.other:
        return '';
    }
  }
}

/// Phase 3: how well the app can print a picked document, decided from its name
/// before the user spends time on setup. Mirrors the Kotlin side
/// (DocxTextExtractor / UnsupportedOfficeFormat) so the UI never promises more.
enum DocumentSupport { full, textOnly, unsupported }

class DocumentSupportInfo {
  const DocumentSupportInfo(this.level, this.message);
  final DocumentSupport level;
  final String message;
}

class DocumentSupportCheck {
  static const _unsupported = {
    'xlsx', 'xlsm', 'xls', 'pptx', 'ppt', 'odt', 'ods', 'odp', 'rtf', 'doc',
  };

  static DocumentSupportInfo check(String fileName, String locale) {
    final ar = locale == 'ar';
    final name = fileName.trim().toLowerCase();
    final dot = name.lastIndexOf('.');
    final ext = dot < 0 ? '' : name.substring(dot + 1);
    if (ext == 'docx') {
      return DocumentSupportInfo(
        DocumentSupport.textOnly,
        ar
            ? 'ملف Word: هيتطبع النص فقط بدون التنسيق والصور. لو محتاج الشكل الأصلي احفظه PDF.'
            : 'Word file: only the text prints, without formatting or images. Save as PDF to keep the layout.',
      );
    }
    if (_unsupported.contains(ext)) {
      return DocumentSupportInfo(
        DocumentSupport.unsupported,
        ar
            ? 'الصيغة دي مش مدعومة للطباعة المباشرة. افتح الملف في تطبيقه وصدّره PDF، وبعدين اختاره هنا.'
            : 'This format cannot be printed directly. Open it in its app, export to PDF, then pick it here.',
      );
    }
    return const DocumentSupportInfo(DocumentSupport.full, '');
  }
}

