/// Rows 50.2, 50.3, 50.4 and 50.7: the short path for a file that already
/// arrived (share sheet) or a job the user prints every day.
///
/// Pure logic. No screen reads it yet: the host does not tell Flutter that a
/// file came from a share (so the confirm screen cannot be opened for exactly
/// that case), and no store keeps settings per finished job. See
/// kQuickPrintHostSupport.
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
  },
  'en': {
    'pages': '{n} pages',
    'print': 'Print',
    'edit': 'Edit',
    'noPrinter': 'No default printer, pick one first',
    'unknownPages': 'Page count not known yet',
  },
};

String quickPrintText(String locale, String key, [Map<String, String> args = const {}]) {
  var s = _xs[locale.startsWith('ar') ? 'ar' : 'en']![key] ?? key;
  args.forEach((k, v) => s = s.replaceAll('{$k}', v));
  return s;
}
