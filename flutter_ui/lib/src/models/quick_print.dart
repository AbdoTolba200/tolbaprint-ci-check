import 'package:flutter/foundation.dart';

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
  });
  final String fileName;
  final int? pages;
  final String printerName;
  final String settingsSummary;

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
    'unknownPages': 'عدد الصفحات غير معروف بعد',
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
    'unknownPages': 'Page count not known yet',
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
