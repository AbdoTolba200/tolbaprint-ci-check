import '../../l10n/app_localizations.dart';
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
    // A picked document whose page count the app never learned is its own
    // reason; the generic line above does not explain it. Zero and below mean
    // "not reported" (the engine's own convention), never "no pages".
    if (!setup.canSubmit && setup.fileName.isNotEmpty && setup.pageCount <= 0) {
      out.add(ReadinessBlocker.pageCountUnknown);
    }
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

  /// Which sentence a failed job's line carries. The decision lives here; the screen only speaks it.
  static LiveFailureLine failureLine(String reason, String explanation) {
    if (explanation.isNotEmpty) return LiveFailureLine.explanation;
    final r = reason.toLowerCase();
    if (r.isEmpty) return LiveFailureLine.unexpected;
    if (r.contains('refused') || r.contains('unreachable')) {
      return LiveFailureLine.unreachable;
    }
    if (r.contains('paper') && r.contains('jam')) return LiveFailureLine.paperJam;
    if (r.contains('out of paper') || r.contains('no paper')) {
      return LiveFailureLine.paperOut;
    }
    if (r.contains('toner') || r.contains('ink')) return LiveFailureLine.lowInk;
    if (r.contains('format') || r.contains('postscript')) {
      return LiveFailureLine.format;
    }
    // No timeout translation, on purpose. "Connection timed out. The printer
    // isn't responding right now." is true only while nothing has been written;
    // once bytes may have gone out the pages can already be moving, and this
    // layer cannot tell the two apart - the host's own message is the only thing
    // here that knows. A confusing truth beats a confident reassurance that
    // invites a second copy of the document.
    if (r.contains('timed out') || r.contains('timeout')) {
      return LiveFailureLine.transportWords;
    }
    // Nothing we can name. Split by shape, because the two are not the same thing:
    // a printer's own short text ("SERVICE_CALL_0421") is what the user can compare
    // with the panel in front of them, so it is shown exactly as sent - row 52.9.
    // The transport's own dump ("IPP Print-Job failed: ... [class=..., http=...,
    // ipp=...]") is machine output on an Arabic screen and is not a message any
    // printer sent, so that one is replaced by the neutral sentence. The neutral
    // sentence claims nothing about the pages, so it does not break the timeout
    // rule above; the machine text stays in the stored diagnostic for support.
    if (_looksLikeTransportDump(r)) return LiveFailureLine.unexpected;
    return LiveFailureLine.transportWords;
  }

  /// True when [reason] is the app's own transport diagnostic rather than printer text.
  ///
  /// Checked only after every named reason above, so "connection refused" inside a
  /// dump still gets its readable line: that is a fact about the user's printer.
  /// This catches the shape nothing can read.
  static bool _looksLikeTransportDump(String r) =>
      r.startsWith('ipp print-job failed') ||
      r.contains('class=') ||
      r.contains('http=') ||
      r.contains('ipp=') ||
      r.contains('outcome=');

  /// The sentence itself, so the fallback is a total switch rather than a
  /// string that leaks through when nothing matches.
  static String failureLineText(
    AppLocalizations l10n,
    String reason,
    String explanation,
  ) {
    switch (failureLine(reason, explanation)) {
      case LiveFailureLine.explanation:
        return explanation;
      case LiveFailureLine.transportWords:
        return reason;
      case LiveFailureLine.unreachable:
        return l10n.liveErrUnreachable;
      case LiveFailureLine.paperJam:
        return l10n.liveErrPaperJam;
      case LiveFailureLine.paperOut:
        return l10n.liveErrPaperOut;
      case LiveFailureLine.lowInk:
        return l10n.liveErrLowInk;
      case LiveFailureLine.format:
        return l10n.liveErrFormat;
      case LiveFailureLine.unexpected:
        return l10n.liveErrUnexpected;
    }
  }
}

/// The sentence a failed job's line carries, decided before any text is chosen.
enum LiveFailureLine {
  /// The host already wrote a line for this row: show it as it came.
  explanation,

  /// A timeout: the transport's own words, never a translation.
  transportWords,

  /// Nothing opened, so the network advice is sound.
  unreachable,
  paperJam,
  paperOut,
  lowInk,
  format,

  /// Nothing we can name: the neutral sentence, never the raw machine text.
  unexpected,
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
  /// Formats the native router prints as TEXT ONLY, with the native note (spec 8.46: never claim
  /// support from readable text). None of these is "supported" and none is "unsupported": the file
  /// prints, and the layout is lost. The notes mirror DocxTextExtractor.NOTE_* word for word in Arabic.
  static const _sheets = {'xlsx', 'xlsm', 'xls', 'ods'};
  static const _slides = {'pptx', 'ppt', 'odp'};
  static const _textDocs = {'docx', 'odt', 'rtf', 'doc'};

  static const _imageExts = {
    'jpg', 'jpeg', 'png', 'gif', 'bmp', 'webp', 'tif', 'tiff',
  };

  /// The MIME type the host core actually submits for [ext]; the document
  /// picker's own [mimeType] wins when it provides one.
  static String mimeFor(String ext, String mimeType) {
    if (mimeType.isNotEmpty) return mimeType.toLowerCase();
    switch (ext) {
      case 'pdf':
        return 'application/pdf';
      case 'jpg':
      case 'jpeg':
        return 'image/jpeg';
      case 'png':
        return 'image/png';
      case 'gif':
        return 'image/gif';
      case 'bmp':
        return 'image/bmp';
      case 'webp':
        return 'image/webp';
      case 'tif':
      case 'tiff':
        return 'image/tiff';
    }
    return '';
  }

  /// [documentFormats]: the formats the selected printer REPORTED via IPP
  /// document-format-supported (persisted in capabilitiesJson). Empty = the
  /// printer never reported formats, so nothing extra is claimed. When it is
  /// non-empty and the file's actual format is not listed, a warn-not-block
  /// note is added: the printer may reject the file, PDF is the reliable
  /// choice. application/octet-stream counts as "accepts raw streams" (no
  /// conclusion drawn); image/urf (AirPrint raster) counts as JPEG/PNG.
  static DocumentSupportInfo check(
    String fileName,
    String locale, {
    List<String> documentFormats = const [],
    String mimeType = '',
  }) {
    final ar = locale == 'ar';
    final name = fileName.trim().toLowerCase();
    final dot = name.lastIndexOf('.');
    final ext = dot < 0 ? '' : name.substring(dot + 1);
    if (_sheets.contains(ext)) {
      return DocumentSupportInfo(
        DocumentSupport.textOnly,
        ar
            ? 'يُطبع النص فقط: كل صف في سطر، والخلايا مفصولة بعلامة جدولة؛ التنسيق والألوان والصور لا تُطبع.'
            : 'Text only: one row per line, cells separated by a tab. Formatting, colours and images are not printed.',
      );
    }
    if (_slides.contains(ext)) {
      return DocumentSupportInfo(
        DocumentSupport.textOnly,
        ar
            ? 'تُطبع الشرائح كنص، شريحة بعد شريحة؛ التخطيط والخلفيات والصور لا تُطبع.'
            : 'Slides print as text, one after another. Layout, backgrounds and images are not printed.',
      );
    }
    if (_textDocs.contains(ext)) {
      return DocumentSupportInfo(
        DocumentSupport.textOnly,
        ar
            ? 'يُطبع النص فقط: التنسيق والجداول والصور والألوان لا تُطبع.'
            : 'Text only: formatting, tables, images and colours are not printed.',
      );
    }
    if (documentFormats.isNotEmpty && (ext == 'pdf' || _imageExts.contains(ext))) {
      final formats = documentFormats.map((f) => f.toLowerCase()).toSet();
      if (!formats.contains('application/octet-stream')) {
        final actual = mimeFor(ext, mimeType);
        final urfCoversImage = (actual == 'image/jpeg' || actual == 'image/png') &&
            formats.contains('image/urf');
        if (!formats.contains(actual) && !urfCoversImage) {
          return DocumentSupportInfo(
            DocumentSupport.textOnly,
            ar
                ? 'لم تبلغ الطابعة عن قبول صيغة هذا الملف ضمن صيغها المعلنة (${documentFormats.take(4).join('، ')}). قد ترفض الملف أو تطبع ناتجاً غير صالح؛ PDF هو الخيار المضمون.'
                : "The printer's reported formats (${documentFormats.take(4).join(', ')}) do not list this file's format. It may reject the file or print invalid output; PDF is the reliable choice.",
          );
        }
      }
    }
    return const DocumentSupportInfo(DocumentSupport.full, '');
  }
}

