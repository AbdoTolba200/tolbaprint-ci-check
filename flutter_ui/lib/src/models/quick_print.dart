import 'package:flutter/foundation.dart';

import 'app_models.dart';

/// Rows 50.2, 50.3, 50.4 and 50.7: the short path for a file that already
/// arrived (share sheet) or a job the user prints every day.
///
/// The host now rings a doorbell for a shared file (50.3, see [shareArrived]).
/// Still missing: a store that keeps settings per finished job (50.4), so
/// kQuickPrintHostSupport stays false.
const bool kQuickPrintHostSupport = false;

class FinishedPrint {
  const FinishedPrint({
    required this.printerId,
    required this.docKind,
    required this.succeeded,
    required this.settings,
    required this.at,
  });
  final String printerId;
  final String docKind;
  final bool succeeded;
  final Map<String, String> settings;
  final int at;

  /// One entry of the host's `getFinishedPrints` / `getLastSuccessfulSettings`
  /// (F32). The host lists printer-confirmed prints only, so every entry is a
  /// success. Null when the entry has no printer id or file type: nothing is
  /// made up. Only string settings are taken, under the setup's own key names
  /// (the host says `duplex`, the draft says `duplexMode`). A value the host did
  /// not record (null) or sent as another type is left out.
  static FinishedPrint? fromHostMap(Map<dynamic, dynamic>? m) {
    if (m == null) return null;
    final printerId = m['printerId']?.toString() ?? '';
    final kind = (m['fileType']?.toString() ?? '').trim().toLowerCase();
    if (printerId.isEmpty || kind.isEmpty) return null;
    final sent = m['settingsSent'];
    final settings = <String, String>{};
    if (sent is Map) {
      for (final e in sent.entries) {
        final key = e.key.toString() == 'duplex' ? 'duplexMode' : e.key.toString();
        final v = e.value;
        if (v is String && v.trim().isNotEmpty) settings[key] = v.trim();
      }
    }
    final at = m['completedAt'];
    return FinishedPrint(
      printerId: printerId,
      docKind: kind,
      succeeded: true,
      settings: settings,
      at: at is num ? at.toInt() : 0,
    );
  }
}

/// 50.4: the last SUCCESSFUL print of the same kind of document on the same
/// printer. A newer failed print is skipped, and so is a print of another kind
/// or on another printer. Null when there is none (nothing is made up).
FinishedPrint? pickRepeatSettings(
  Iterable<FinishedPrint> history, {
  required String printerId,
  required String docKind,
}) {
  FinishedPrint? best;
  for (final h in history) {
    if (!h.succeeded || h.printerId != printerId || h.docKind != docKind) continue;
    if (best == null || h.at > best.at) best = h;
  }
  return best;
}

/// 50.4: the settings of [last] that this printer still offers. A value that is
/// not in [allowedIds] for its key is dropped, never applied: an unsupported
/// option cannot come back through a remembered print. Null [last] gives {}.
Map<String, String> seedFromLastSuccess(
  FinishedPrint? last,
  Map<String, Iterable<String>> allowedIds,
) {
  if (last == null) return const {};
  final out = <String, String>{};
  for (final e in allowedIds.entries) {
    final v = last.settings[e.key];
    if (v != null && v.isNotEmpty && e.value.contains(v)) out[e.key] = v;
  }
  return out;
}

/// 50.3: set by the app when the host has a shared file waiting (the
/// `shared_file` doorbell, or the check at startup). The share card opens on it.
final ValueNotifier<bool> shareArrived = ValueNotifier<bool>(false);

/// The shared file the card is about, as `takePendingSharedFile` reported it.
final ValueNotifier<SharedFileVm?> pendingSharedFile = ValueNotifier<SharedFileVm?>(null);

/// What `takePendingSharedFile` returns. Nothing is filled in that the host did
/// not send.
class SharedFileVm {
  const SharedFileVm({
    required this.hasFile,
    required this.count,
    required this.fileName,
    required this.mimeType,
    required this.sizeBytes,
    required this.verdict,
    required this.label,
    required this.note,
    required this.opensFirstOnly,
    this.pageCount = 0,
    this.pageCountStatus = '',
    this.pageCountNote = '',
  });

  final bool hasFile;
  final int count;
  final String fileName;
  final String mimeType;
  final int sizeBytes;
  final String verdict;
  final String label;
  final String note;
  final bool opensFirstOnly;

  /// 50.34: the page count read at intake, on the same pass that reads the name. 0 when the host
  /// counted nothing, and [pageCountStatus] says which of the three answers that is.
  final int pageCount;
  final String pageCountStatus;

  /// The host's own words for why a count is missing. Not shown as prose in an English UI; the
  /// card renders the status in the user's language and this is kept for the record.
  final String pageCountNote;

  factory SharedFileVm.fromMap(Map<dynamic, dynamic> m) {
    int n(dynamic v) => v is num ? v.toInt() : 0;
    String t(dynamic v) => v?.toString() ?? '';
    return SharedFileVm(
      hasFile: m['hasFile'] == true,
      count: n(m['count']),
      fileName: t(m['fileName']),
      mimeType: t(m['mimeType']),
      sizeBytes: n(m['sizeBytes']),
      verdict: t(m['verdict']),
      label: t(m['label']),
      note: t(m['note']),
      opensFirstOnly: m['opensFirstOnly'] == true,
      pageCount: n(m['pageCount']),
      pageCountStatus: t(m['pageCountStatus']),
      pageCountNote: t(m['pageCountNote']),
    );
  }
}

/// What the one confirm screen shows for a shared file (50.3).
class ShareConfirm {
  const ShareConfirm({
    required this.fileName,
    required this.pages,
    required this.printerName,
    required this.settingsSummary,
    this.printer,
    this.pagesState = '',
    this.previewSeen = false,
  });
  final String fileName;
  final int? pages;

  /// 50.34: which of the three answers the page line has. [pages] carries the number when the
  /// status is COUNTED; UNREADABLE means the file could not be read at all and is a reason to
  /// stop; DEFERRED means the count is only known once the document is laid out. Empty means
  /// nothing was read yet, and the card says so in its own words.
  final String pagesState;

  /// 50.34: whether the user has been through the preview. Until they have, Edit is the primary
  /// control on the card and Print is the quieter one, because the card can otherwise send a job
  /// with nothing but a file name in front of the user.
  final bool previewSeen;
  final String printerName;
  final String settingsSummary;

  /// 50.31: the chosen printer itself, so the confirm step can show the photo
  /// and the note that tell two printers of the same model apart. Null when the
  /// app has no default printer: the card says so instead of guessing one.
  final PrinterSummaryVm? printer;

  /// Print is offered only when every part is known. A missing printer or file
  /// name sends the user to the full path instead of printing blind.
  bool get canPrint => fileName.isNotEmpty && printerName.isNotEmpty && (pages ?? 0) > 0;
}

/// 50.7: taps from the share sheet to a sent job. The share lands on the
/// confirm screen (step 1 is the share itself), Print is step 2.
const int kMaxStepsFromShare = 2;
int stepsFromShare({required bool canPrint}) => canPrint ? 2 : 3;

const Map<String, Map<String, String>> _xs = {
  'ar': {
    'pages': '{n} صفحة',
    'print': 'طباعة',
    'edit': 'تعديل',
    'noPrinter': 'لا توجد طابعة افتراضية، اختر طابعة أولًا',
    'choosePrinter': 'اختر طابعة',
    'addPrinter': 'إضافة طابعة',
    'pickPrinterTitle': 'تعيين طابعة افتراضية',
    'setDefaultFailed': 'تعذر تعيين الطابعة الافتراضية',
    'unknownPages': 'عدد الصفحات غير معروف بعد',
    'pagesUnreadable': 'تعذّرت قراءة عدد صفحات هذا الملف.',
    'pagesDeferred': 'يُقرأ عدد الصفحات عند فتح المستند.',
    'printPages': 'طباعة {n} صفحات',
    'dismiss': 'إلغاء',
    'openFailed': 'تعذر فتح الملف. جرّب تعديل الإعدادات أو اختر الملف من جديد.',
    'cannotNow': 'الطابعة لا تستطيع تنفيذ هذه المهمة الآن. لم يُرسل شيء.',
    'firstOnly': 'وصلت {n} ملفات. يُفتح أولها فقط.',
  },
  'en': {
    'pages': '{n} pages',
    'print': 'Print',
    'edit': 'Edit',
    'noPrinter': 'No default printer, pick one first',
    'choosePrinter': 'Choose a printer',
    'addPrinter': 'Add a printer',
    'pickPrinterTitle': 'Set a default printer',
    'setDefaultFailed': 'Could not set the default printer',
    'unknownPages': 'Page count not known yet',
    'pagesUnreadable': 'This file\'s page count could not be read.',
    'pagesDeferred': 'The page count is read when the document is opened.',
    'printPages': 'Print {n} pages',
    'dismiss': 'Cancel',
    'openFailed': 'Could not open the file. Try Edit, or pick the file again.',
    'cannotNow': 'The printer cannot do this job now. Nothing was sent.',
    'firstOnly': '{n} files arrived. Only the first one opens.',
  },
};

String quickPrintText(String locale, String key, [Map<String, String> args = const {}]) {
  var s = _xs[locale.startsWith('ar') ? 'ar' : 'en']![key] ?? key;
  args.forEach((k, v) => s = s.replaceAll('{$k}', v));
  return s;
}
